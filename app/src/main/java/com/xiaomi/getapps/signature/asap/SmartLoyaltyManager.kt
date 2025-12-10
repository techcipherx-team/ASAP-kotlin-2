package com.xiaomi.getapps.signature.asap

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.*

class SmartLoyaltyManager private constructor() {
    companion object {
        private const val TAG = "SmartLoyaltyManager"
        private const val SUPABASE_URL = "https://locqywbjjgqsbeewilip.supabase.co"
        private const val SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqamdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjQzODQ2NTMsImV4cCI6MjA3OTk2MDY1M30.2ygHpYUD78l8QnhGBGD5XQBTp_7REdkIUIO7RcbMFIg"
        private const val ACTION_EMAIL = 1

        @Volatile
        private var INSTANCE: SmartLoyaltyManager? = null

        private lateinit var ctx: Context

        fun init(context: Context) {
            ctx = context.applicationContext
        }

        fun getInstance(): SmartLoyaltyManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SmartLoyaltyManager().also { INSTANCE = it }
            }
        }
    }

    private val client = OkHttpClient()

    // Public models
    data class LoyaltyData(
        val totalPoints: Int = 0,
        val emailCount: Int = 0,
        val emailPoints: Int = 0,
        val emailThreshold: Int = 10,
        val emailsUntilNextPoint: Int = 0,
        val transactions: List<LoyaltyTransaction> = emptyList()
    )

    data class LoyaltyTransaction(
        val id: String,
        val txType: String,
        val actionId: Int?,
        val reason: String?,
        val points: Int,
        val createdAt: String
    )

    // --- helpers to read tokens / user id from SharedPreferences ---
    private fun getSharedPrefs() = ctx.getSharedPreferences("supabase_auth", Context.MODE_PRIVATE)

    private suspend fun getAccessToken(): String? = withContext(Dispatchers.IO) {
        try {
            getSharedPrefs().getString("access_token", null)
        } catch (e: Exception) {
            Log.e(TAG, "getAccessToken error: ${e.message}")
            null
        }
    }

    private fun decodeJwtSub(jwt: String): String? {
        try {
            val parts = jwt.split(".")
            if (parts.size < 2) return null
            val payload = parts[1]
            val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val json = String(decoded, StandardCharsets.UTF_8)
            val obj = JSONObject(json)
            return obj.optString("sub", null)
        } catch (e: Exception) {
            Log.e(TAG, "decodeJwtSub error: ${e.message}")
            return null
        }
    }

    private suspend fun getUserId(): String? = withContext(Dispatchers.IO) {
        // prefer explicit stored userId else decode from token
        val prefs = getSharedPrefs()
        val stored = prefs.getString("user_id", null)
        if (!stored.isNullOrBlank()) return@withContext stored
        val token = prefs.getString("access_token", null) ?: return@withContext null
        decodeJwtSub(token)
    }

    private suspend fun getUserEmail(): String? = withContext(Dispatchers.IO) {
        try {
            val prefs = getSharedPrefs()
            val stored = prefs.getString("user_email", null)
            if (!stored.isNullOrBlank()) return@withContext stored
            val token = prefs.getString("access_token", null) ?: return@withContext null
            // Decode email from JWT token
            val parts = token.split(".")
            if (parts.size < 2) return@withContext null
            val payload = parts[1]
            val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val json = String(decoded, StandardCharsets.UTF_8)
            val obj = JSONObject(json)
            return@withContext obj.optString("email", null)
        } catch (e: Exception) {
            Log.e(TAG, "getUserEmail error: ${e.message}")
            null
        }
    }

    // -------------------- RPC: increment + award --------------------
    /**
     * Call RPC increment_action_and_check_threshold(p_user_id uuid, p_action_type text)
     * Returns parsed JSON result or null on failure
     */
    suspend fun rpcIncrementAndAwardEmail(): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val userEmail = getUserEmail() ?: return@withContext null
            val accessToken = getAccessToken() ?: return@withContext null

            Log.d(TAG, "=== Direct Increment (App Logic) ===")
            Log.d(TAG, "User Email: $userEmail")

            // Step 1: Get or create user
            val userId = getOrCreateUserId(userEmail, accessToken)
            if (userId == null) {
                Log.e(TAG, "Failed to get/create user")
                return@withContext null
            }
            Log.d(TAG, "User ID obtained: $userId")

            // Step 2: Directly increment action_counter via REST API
            val incrementResult = directIncrementActionCounter(userId, accessToken)
            if (incrementResult == null) {
                Log.e(TAG, "Failed to increment action counter")
                return@withContext null
            }
            
            Log.d(TAG, "Action counter incremented: $incrementResult")
            
            // Step 3: Get current count
            val currentCount = getActionCount(userId, accessToken)
            Log.d(TAG, "Current action count: $currentCount")
            
            // Step 4: Check if threshold is met (10 emails = 1 point)
            if (currentCount != null && currentCount >= 10 && (currentCount - 1) < 10) {
                Log.d(TAG, "Threshold met! Awarding 1 point")
                
                // Award loyalty point
                awardLoyaltyPoint(userId, accessToken)
            }
            
            // Step 5: Get updated loyalty data
            val loyaltyData = callGetUserLoyaltySummary(userId, accessToken)
            
            return@withContext loyaltyData
        } catch (e: Exception) {
            Log.e(TAG, "rpcIncrementAndAwardEmail exception: ${e.message}", e)
            e.printStackTrace()
            null
        }
    }

    private suspend fun directIncrementActionCounter(userId: String, accessToken: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "--- Incrementing action counter for user: $userId ---")
            Log.d(TAG, "Access token: ${accessToken.take(20)}...")
            
            // Try to insert directly - if it fails due to unique constraint, update instead
            val insertPayload = JSONObject()
            insertPayload.put("user_id", userId)
            insertPayload.put("action_type", "email_sent")
            insertPayload.put("count", 1)

            val insertUrl = "$SUPABASE_URL/rest/v1/action_counter"
            Log.d(TAG, "POST URL: $insertUrl")
            Log.d(TAG, "POST payload: $insertPayload")
            
            val insertReq = Request.Builder()
                .url(insertUrl)
                .post(insertPayload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=representation")
                .build()

            Log.d(TAG, "Sending POST request...")
            val insertResp = client.newCall(insertReq).execute()
            val insertBody = insertResp.body?.string()
            Log.d(TAG, "POST response code: ${insertResp.code}")
            Log.d(TAG, "POST response body: $insertBody")
            Log.d(TAG, "POST response message: ${insertResp.message}")

            // If insert succeeds (201 Created), return success
            if (insertResp.code == 201) {
                Log.d(TAG, "✓ Successfully inserted new record with count 1")
                return@withContext JSONObject().apply { put("count", 1) }
            }
            
            // If conflict (409), update the existing record
            if (insertResp.code == 409) {
                Log.d(TAG, "Record already exists (409), updating...")
                
                // Get current count first
                val getUrl = "$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$userId&action_type=eq.email_sent&select=count"
                Log.d(TAG, "GET URL: $getUrl")
                
                val getReq = Request.Builder()
                    .url(getUrl)
                    .get()
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .build()

                Log.d(TAG, "Sending GET request...")
                val getResp = client.newCall(getReq).execute()
                val getBody = getResp.body?.string()
                Log.d(TAG, "GET response code: ${getResp.code}, body: $getBody")

                if (getResp.isSuccessful && !getBody.isNullOrBlank()) {
                    try {
                        val arr = JSONArray(getBody)
                        if (arr.length() > 0) {
                            val currentCount = arr.getJSONObject(0).optInt("count", 0)
                            val newCount = currentCount + 1
                            Log.d(TAG, "Current count: $currentCount, new count: $newCount")
                            
                            // Update with new count
                            val updatePayload = JSONObject()
                            updatePayload.put("count", newCount)

                            val updateUrl = "$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$userId&action_type=eq.email_sent"
                            Log.d(TAG, "PATCH URL: $updateUrl")
                            Log.d(TAG, "PATCH payload: $updatePayload")
                            
                            val updateReq = Request.Builder()
                                .url(updateUrl)
                                .patch(updatePayload.toString().toRequestBody("application/json".toMediaType()))
                                .addHeader("apikey", SUPABASE_ANON_KEY)
                                .addHeader("Authorization", "Bearer $accessToken")
                                .addHeader("Content-Type", "application/json")
                                .addHeader("Prefer", "return=representation")
                                .build()

                            Log.d(TAG, "Sending PATCH request...")
                            val updateResp = client.newCall(updateReq).execute()
                            val updateBody = updateResp.body?.string()
                            Log.d(TAG, "PATCH response code: ${updateResp.code}")
                            Log.d(TAG, "PATCH response body: $updateBody")

                            if (updateResp.isSuccessful) {
                                Log.d(TAG, "✓ Successfully updated count to $newCount")
                                return@withContext JSONObject().apply { put("count", newCount) }
                            } else {
                                Log.e(TAG, "✗ PATCH failed: ${updateResp.code} - ${updateResp.message}")
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error parsing GET response: ${e.message}", e)
                    }
                } else {
                    Log.e(TAG, "GET request failed: ${getResp.code}")
                }
            }
            
            // If we get here, something went wrong
            Log.e(TAG, "✗ POST failed with code: ${insertResp.code} - ${insertResp.message}")
            Log.e(TAG, "Response body: $insertBody")
            null
        } catch (e: Exception) {
            Log.e(TAG, "✗ directIncrementActionCounter exception: ${e.message}", e)
            e.printStackTrace()
            null
        }
    }

    private suspend fun getActionCount(userId: String, accessToken: String): Int? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$userId&action_type=eq.email_sent&select=count")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val arr = JSONArray(body)
                    if (arr.length() > 0) {
                        return@withContext arr.getJSONObject(0).optInt("count", 0)
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "getActionCount error: ${e.message}", e)
            null
        }
    }

    private suspend fun awardLoyaltyPoint(userId: String, accessToken: String): Boolean = withContext(Dispatchers.IO) {
        try {
            // Insert transaction
            val txPayload = JSONObject()
            txPayload.put("user_id", userId)
            txPayload.put("action_type", "email_sent")
            txPayload.put("transaction_type", "earned")
            txPayload.put("points", 1)
            txPayload.put("description", "Threshold reached: 10 email_sent actions")
            txPayload.put("created_at", "now()")

            val txReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions")
                .post(txPayload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()

            val txResp = client.newCall(txReq).execute()
            Log.d(TAG, "Award transaction response: ${txResp.code}")

            // Update total points
            val pointsPayload = JSONObject()
            pointsPayload.put("user_id", userId)
            pointsPayload.put("total_points", 1)
            pointsPayload.put("created_at", "now()")
            pointsPayload.put("updated_at", "now()")

            val pointsReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$userId")
                .patch(pointsPayload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()

            val pointsResp = client.newCall(pointsReq).execute()
            Log.d(TAG, "Award points response: ${pointsResp.code}")

            return@withContext txResp.isSuccessful && pointsResp.isSuccessful
        } catch (e: Exception) {
            Log.e(TAG, "awardLoyaltyPoint error: ${e.message}", e)
            false
        }
    }

    private suspend fun getOrCreateUserId(userEmail: String, accessToken: String): String? = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject()
            payload.put("p_email", userEmail)

            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_or_create_user")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                Log.d(TAG, "Get/create user response: code=${resp.code}, body=$body")
                
                if (!resp.isSuccessful || body.isNullOrBlank()) {
                    Log.e(TAG, "Failed to get/create user: ${resp.code}")
                    return@withContext null
                }
                
                // Parse UUID from response
                val trimmed = body.trim()
                val userId = if (trimmed.startsWith("[")) {
                    val arr = JSONArray(trimmed)
                    if (arr.length() > 0) arr.getString(0) else null
                } else if (trimmed.startsWith("\"")) {
                    trimmed.removePrefix("\"").removeSuffix("\"")
                } else {
                    trimmed
                }
                
                Log.d(TAG, "Extracted user ID: $userId")
                return@withContext userId
            }
        } catch (e: Exception) {
            Log.e(TAG, "getOrCreateUserId error: ${e.message}", e)
            null
        }
    }

    // -------------------- Fetch loyalty data --------------------
    /**
     * Public method to get aggregated loyalty data for the current user
     */
    suspend fun processEmailAction(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val userEmail = getUserEmail() ?: return@withContext Result.failure(Exception("User email not found"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("Access token not found"))

            Log.d(TAG, "=== Processing Email Action ===")
            Log.d(TAG, "User Email: $userEmail")

            // Step 1: Get or create user
            val userId = getOrCreateUserId(userEmail, accessToken)
            if (userId == null) {
                Log.e(TAG, "Failed to get/create user")
                return@withContext Result.failure(Exception("Failed to get/create user"))
            }
            Log.d(TAG, "User ID obtained: $userId")

            // Step 2: Call increment function
            val incrementResult = rpcIncrementAndAwardEmail()
            if (incrementResult == null) {
                Log.e(TAG, "RPC increment failed")
                return@withContext Result.failure(Exception("Failed to increment action"))
            }
            
            Log.d(TAG, "RPC Response: $incrementResult")
            Log.d(TAG, "Action count: ${incrementResult.optInt("action_count", 0)}")
            Log.d(TAG, "Points awarded: ${incrementResult.optInt("points_awarded", 0)}")
            Log.d(TAG, "Total points: ${incrementResult.optInt("total_points", 0)}")

            // Step 3: Fetch updated data
            val loyaltyData = getLoyaltyData()
            
            return@withContext loyaltyData
        } catch (e: Exception) {
            Log.e(TAG, "processEmailAction error: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun getLoyaltyData(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val userEmail = getUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No token"))

            // Get user ID
            val userId = getOrCreateUserId(userEmail, accessToken) ?: return@withContext Result.failure(Exception("Failed to get user ID"))

            // Call RPC to get loyalty summary
            val summaryJson = callGetUserLoyaltySummary(userId, accessToken)
            
            if (summaryJson == null) {
                return@withContext Result.failure(Exception("Failed to fetch loyalty summary"))
            }

            // Get transactions
            val transactions = fetchTransactions(userId, accessToken, limit = 20)

            Result.success(
                LoyaltyData(
                    totalPoints = summaryJson.optInt("total_points", 0),
                    emailCount = summaryJson.optInt("email_count", 0),
                    emailPoints = summaryJson.optInt("email_points_earned", 0),
                    emailThreshold = summaryJson.optInt("email_threshold", 10),
                    emailsUntilNextPoint = summaryJson.optInt("emails_until_next_point", 10),
                    transactions = transactions
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "getLoyaltyData error: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun callGetUserLoyaltySummary(userId: String, accessToken: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject()
            payload.put("p_user_id", userId)

            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                Log.d(TAG, "Loyalty summary response: code=${resp.code}, body=$body")
                
                if (!resp.isSuccessful || body.isNullOrBlank()) {
                    return@withContext null
                }
                
                val trimmed = body.trim()
                return@withContext if (trimmed.startsWith("[")) {
                    val arr = JSONArray(trimmed)
                    if (arr.length() > 0) arr.getJSONObject(0) else null
                } else {
                    JSONObject(trimmed)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "callGetUserLoyaltySummary error: ${e.message}", e)
            null
        }
    }

    private fun fetchThresholdForAction(actionId: Int, accessToken: String): Int? {
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/thresholds?action_id=eq.$actionId&select=threshold")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return null
                if (!resp.isSuccessful) return null
                val arr = JSONArray(body)
                if (arr.length() == 0) return null
                return arr.getJSONObject(0).optInt("threshold", 10)
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchThreshold error: ${e.message}")
            return null
        }
    }

    private fun fetchTotalPoints(userId: String, accessToken: String): Int {
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$userId&select=total_points")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return 0
                if (!resp.isSuccessful) return 0
                val arr = JSONArray(body)
                if (arr.length() == 0) return 0
                return arr.getJSONObject(0).optInt("total_points", 0)
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchTotalPoints error: ${e.message}")
            return 0
        }
    }

    private fun fetchEmailCount(userId: String, accessToken: String): Int {
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$userId&action=eq.$ACTION_EMAIL&select=count")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return 0
                if (!resp.isSuccessful) return 0
                val arr = JSONArray(body)
                if (arr.length() == 0) return 0
                // count column might be returned as string or number
                return arr.getJSONObject(0).optInt("count", 0)
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchEmailCount error: ${e.message}")
            return 0
        }
    }

    private fun fetchTransactions(userId: String, accessToken: String, limit: Int = 20): List<LoyaltyTransaction> {
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions?user_id=eq.$userId&order=created_at.desc&limit=$limit")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return emptyList()
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(body)
                val list = mutableListOf<LoyaltyTransaction>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        LoyaltyTransaction(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            txType = o.optString("transaction_type", "earned"),
                            actionId = if (o.has("action_type") && !o.isNull("action_type")) {
                                when (o.getString("action_type")) {
                                    "email_sent" -> 1
                                    else -> 0
                                }
                            } else null,
                            reason = o.optString("description", null),
                            points = o.optInt("points", 0),
                            createdAt = o.optString("created_at", "")
                        )
                    )
                }
                return list
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchTransactions error: ${e.message}", e)
            return emptyList()
        }
    }
}

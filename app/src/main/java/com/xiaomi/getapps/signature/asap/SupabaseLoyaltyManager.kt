package com.xiaomi.getapps.signature.asap

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Supabase Loyalty Manager - Stores all data in Supabase
 * Uses the existing database schema
 */
class SupabaseLoyaltyManager private constructor() {
    
    companion object {
        private const val SUPABASE_URL = "https://locqywbjjgqsbeewilip.supabase.co"
        private const val SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqagdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3MzQxMDAzMDEsImV4cCI6MjA0OTY3NjMwMX0.4b5Z8FQzYYL_tM1_I_9d4z3xT-5Q2VnYKlMmJqZJQqY"
        
        @Volatile
        private var INSTANCE: SupabaseLoyaltyManager? = null
        
        fun getInstance(): SupabaseLoyaltyManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SupabaseLoyaltyManager().also { INSTANCE = it }
            }
        }
        
        private lateinit var context: Context
        
        fun init(context: Context) {
            this.context = context.applicationContext
        }
    }
    
    private val client = OkHttpClient()
    
    // Data classes
    data class LoyaltyData(
        val totalPoints: Int = 0,
        val emailCount: Int = 0,
        val emailPoints: Int = 0,
        val emailThreshold: Int = 10,
        val transactions: List<Transaction> = emptyList()
    )
    
    data class Transaction(
        val id: String,
        val action: String,
        val type: String,
        val points: Int,
        val createdAt: String,
        val reason: String? = null
    )
    
    private suspend fun getAccessToken(): String? {
        return try {
            val prefs = context.getSharedPreferences("supabase_auth", Context.MODE_PRIVATE)
            prefs.getString("access_token", null)
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Error getting access token: ${e.message}")
            null
        }
    }
    
    private suspend fun getCurrentUserEmail(): String? {
        return try {
            val prefs = context.getSharedPreferences("supabase_auth", Context.MODE_PRIVATE)
            prefs.getString("user_email", null)
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Error getting user email: ${e.message}")
            null
        }
    }
    
    /**
     * Process email action - uses new database structure with UUID user IDs
     */
    suspend fun processEmailAction(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val email = getCurrentUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))
            
            Log.d("SupabaseLoyaltyManager", "Processing email action for: $email")
            
            // 1. Get or create user ID
            val created = ensureUser(email, accessToken)
            if (!created) return@withContext Result.failure(Exception("Failed to get/create user"))
            val rpcResult = incrementActionByEmail(email, accessToken)
            if (!rpcResult) {
                return@withContext Result.failure(Exception("Failed to process action"))
            }
            
            // 3. Get updated stats
            val stats = getLoyaltyData()
            
            Log.d("SupabaseLoyaltyManager", "Email action completed. Stats: $stats")
            stats
            
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Process email action error: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    /**
     * Get current loyalty data from Supabase - uses new database structure
     */
    suspend fun getLoyaltyData(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val email = getCurrentUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))
            
            Log.d("SupabaseLoyaltyManager", "Fetching loyalty data for: $email")
            
            // 1. Get or create user ID
            val created = ensureUser(email, accessToken)
            if (!created) return@withContext Result.failure(Exception("Failed to get/create user"))
            val loyaltySummary = getUserLoyaltySummaryByEmail(email, accessToken)
            val userUuid = getUserIdByEmail(email, accessToken)
            val transactions = if (userUuid != null) getTransactions(userUuid, accessToken) else emptyList()
            
            val stats = LoyaltyData(
                totalPoints = loyaltySummary.optInt("total_points", 0),
                emailCount = loyaltySummary.optInt("email_count", 0),
                emailPoints = loyaltySummary.optInt("email_points_earned", 0),
                emailThreshold = loyaltySummary.optInt("email_threshold", 10),
                transactions = transactions
            )
            
            Log.d("SupabaseLoyaltyManager", "Current stats: $stats")
            Result.success(stats)
            
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Get loyalty data error: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun getUserIdByEmail(email: String, accessToken: String): String? {
        return try {
            val enc = java.net.URLEncoder.encode(email, "UTF-8")
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/users?email=eq.$enc&select=user_id&limit=1")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && !body.isNullOrBlank()) {
                val arr = org.json.JSONArray(body)
                if (arr.length() > 0) arr.getJSONObject(0).optString("user_id", null) else null
            } else null
        } catch (_: Exception) {
            null
        }
    }
    
    private suspend fun ensureUser(email: String, accessToken: String): Boolean {
        return try {
            val payload = JSONObject().apply { put("p_email", email) }
            val req1 = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_or_create_user")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp1 = client.newCall(req1).execute()
            if (resp1.isSuccessful) return true
            val req2 = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_or_create_user_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp2 = client.newCall(req2).execute()
            resp2.isSuccessful
        } catch (_: Exception) {
            false
        }
    }
    
    private suspend fun incrementActionByEmail(email: String, accessToken: String): Boolean {
        return try {
            val json = JSONObject().apply {
                put("p_email", email)
                put("p_action_type", "email_sent")
            }
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/increment_action_and_award_points_by_email")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val response = client.newCall(request).execute()
            response.isSuccessful
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun getEmailThreshold(accessToken: String): Pair<Int, Int> {
        return try {
            val req = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_thresholds?action_type=eq.email_sent&select=threshold_count,points_awarded")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && !body.isNullOrBlank()) {
                val arr = org.json.JSONArray(body)
                if (arr.length() > 0) {
                    val o = arr.getJSONObject(0)
                    o.optInt("threshold_count", 10) to o.optInt("points_awarded", 1)
                } else 10 to 1
            } else 10 to 1
        } catch (_: Exception) {
            10 to 1
        }
    }

    private suspend fun getCurrentActionCountByUserId(userId: String, accessToken: String): Int {
        return try {
            val req = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$userId&action_type=eq.email_sent&select=count")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && !body.isNullOrBlank() && body != "[]") {
                val arr = org.json.JSONArray(body)
                if (arr.length() > 0) arr.getJSONObject(0).optInt("count", 0) else 0
            } else 0
        } catch (_: Exception) {
            0
        }
    }

    private suspend fun upsertActionCount(userId: String, newCount: Int, accessToken: String): Boolean {
        return try {
            val encUserId = java.net.URLEncoder.encode(userId, "UTF-8")
            val patchJson = JSONObject().apply {
                put("count", newCount)
                put("updated_at", java.time.OffsetDateTime.now().toString())
            }
            val patchReq = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$encUserId&action_type=eq.email_sent")
                .patch(patchJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val patchResp = client.newCall(patchReq).execute()
            if (patchResp.isSuccessful) return true
            val postJson = JSONObject().apply {
                put("user_id", userId)
                put("action_type", "email_sent")
                put("count", newCount)
                put("created_at", java.time.OffsetDateTime.now().toString())
                put("updated_at", java.time.OffsetDateTime.now().toString())
            }
            val postReq = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter")
                .post(postJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val postResp = client.newCall(postReq).execute()
            postResp.isSuccessful
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun upsertTotalPoints(userId: String, pointsToAdd: Int, accessToken: String): Int {
        return try {
            val encUserId = java.net.URLEncoder.encode(userId, "UTF-8")
            val getReq = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$encUserId&select=total_points")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            val getResp = client.newCall(getReq).execute()
            var current = 0
            if (getResp.isSuccessful) {
                val body = getResp.body?.string()
                if (!body.isNullOrBlank() && body != "[]") {
                    val arr = org.json.JSONArray(body)
                    if (arr.length() > 0) current = arr.getJSONObject(0).optInt("total_points", 0)
                }
            }
            val newTotal = current + pointsToAdd
            val patchJson = JSONObject().apply { put("total_points", newTotal) }
            val patchReq = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$encUserId")
                .patch(patchJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val patchResp = client.newCall(patchReq).execute()
            if (patchResp.isSuccessful) return newTotal
            val postJson = JSONObject().apply {
                put("user_id", userId)
                put("total_points", newTotal)
            }
            val postReq = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points")
                .post(postJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val postResp = client.newCall(postReq).execute()
            if (postResp.isSuccessful) newTotal else current
        } catch (_: Exception) {
            0
        }
    }

    private suspend fun insertTransaction(userId: String, points: Int, accessToken: String): Boolean {
        return try {
            val postJson = JSONObject().apply {
                put("user_id", userId)
                put("action_type", "email_sent")
                put("transaction_type", "earned")
                put("points", points)
                put("description", "Email threshold reached")
            }
            val postReq = okhttp3.Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions")
                .post(postJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val postResp = client.newCall(postReq).execute()
            postResp.isSuccessful
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun fallbackIncrementAndAward(userId: String, accessToken: String): Boolean {
        val (threshold, award) = getEmailThreshold(accessToken)
        val current = getCurrentActionCountByUserId(userId, accessToken)
        val newCount = current + 1
        val upsertOk = upsertActionCount(userId, newCount, accessToken)
        if (!upsertOk) return false
        if (newCount % threshold == 0) {
            val txOk = insertTransaction(userId, award, accessToken)
            upsertTotalPoints(userId, award, accessToken)
            return txOk
        }
        return true
    }
    
    private suspend fun getUserLoyaltySummaryByEmail(email: String, accessToken: String): JSONObject {
        return try {
            val json = JSONObject().apply { put("p_email", email) }
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (response.isSuccessful && !body.isNullOrBlank()) JSONObject(body.trim()) else JSONObject()
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Get loyalty summary error: ${e.message}", e)
            JSONObject()
        }
    }
    
    private suspend fun incrementEmailCount(email: String, accessToken: String): Boolean {
        return try {
            Log.d("SupabaseLoyaltyManager", "Attempting to increment email count for: $email")
            
            // Use RPC function to increment count atomically
            val json = JSONObject().apply {
                put("p_user_id", email)
            }
            
            Log.d("SupabaseLoyaltyManager", "Increment JSON: $json")
            
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/increment_email_count")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            
            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()
            
            Log.d("SupabaseLoyaltyManager", "Increment response code: ${response.code}")
            Log.d("SupabaseLoyaltyManager", "Increment response body: $responseBody")
            
            if (response.isSuccessful) {
                Log.d("SupabaseLoyaltyManager", "Email count incremented successfully")
                true
            } else {
                Log.e("SupabaseLoyaltyManager", "Failed to increment email count: ${response.code} ${response.message}")
                Log.e("SupabaseLoyaltyManager", "Response body: $responseBody")
                false
            }
            
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Increment email count error: ${e.message}", e)
            false
        }
    }
    
    private suspend fun getCurrentEmailCount(email: String, accessToken: String): Int {
        return try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/counter_table?user_id=eq.$email&action=eq.email_sent&select=count")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            
            Log.d("SupabaseLoyaltyManager", "Current count response code: ${response.code}")
            Log.d("SupabaseLoyaltyManager", "Current count response body: $body")
            
            if (response.isSuccessful && body != null) {
                val array = org.json.JSONArray(body)
                if (array.length() > 0) {
                    val obj = array.getJSONObject(0)
                    val count = obj.optInt("count", 0)
                    Log.d("SupabaseLoyaltyManager", "Found existing count: $count")
                    count
                } else {
                    Log.d("SupabaseLoyaltyManager", "No existing count found, starting from 0")
                    0
                }
            } else {
                Log.w("SupabaseLoyaltyManager", "Failed to get current count: ${response.code}")
                0
            }
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Get current count error: ${e.message}")
            0
        }
    }
    
    private suspend fun trackUserAction(email: String, action: String, accessToken: String): Boolean {
        return try {
            val json = JSONObject().apply {
                put("user_id", email)
                put("action_type", action)
                put("action_data", JSONObject())
            }
            
            Log.d("SupabaseLoyaltyManager", "Tracking action: $action for user: $email")
            Log.d("SupabaseLoyaltyManager", "Request JSON: $json")
            
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/user_actions")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            
            Log.d("SupabaseLoyaltyManager", "Making request to: ${request.url}")
            Log.d("SupabaseLoyaltyManager", "Auth token exists: ${accessToken.isNotEmpty()}")
            
            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()
            
            Log.d("SupabaseLoyaltyManager", "Track action response code: ${response.code}")
            Log.d("SupabaseLoyaltyManager", "Track action response body: $responseBody")
            
            if (!response.isSuccessful) {
                Log.e("SupabaseLoyaltyManager", "Failed to track action. Code: ${response.code}, Body: $responseBody")
                return false
            }
            
            true
            
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Track action exception: ${e.message}", e)
            false
        }
    }
    
    private suspend fun getTotalPoints(email: String, accessToken: String): Int {
        return try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$email&select=loyalty_points")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val body = response.body?.string()
                if (!body.isNullOrEmpty() && body != "[]") {
                    val array = org.json.JSONArray(body)
                    if (array.length() > 0) {
                        val obj = array.getJSONObject(0)
                        obj.optInt("loyalty_points", 0)
                    } else {
                        0
                    }
                } else {
                    0
                }
            } else {
                Log.w("SupabaseLoyaltyManager", "Failed to get total points: ${response.code}")
                0
            }
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Get total points error: ${e.message}")
            0
        }
    }
    
    private suspend fun getActionCount(email: String, action: String, accessToken: String): Int {
        return try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$email&action=eq.1&select=count")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val body = response.body?.string()
                if (!body.isNullOrEmpty() && body != "[]") {
                    val array = org.json.JSONArray(body)
                    if (array.length() > 0) {
                        val obj = array.getJSONObject(0)
                        val count = obj.optInt("count", 0)
                        Log.d("SupabaseLoyaltyManager", "Found email count: $count")
                        count
                    } else {
                        Log.d("SupabaseLoyaltyManager", "No email count found, returning 0")
                        0
                    }
                } else {
                    Log.d("SupabaseLoyaltyManager", "Empty response, returning 0")
                    0
                }
            } else {
                Log.w("SupabaseLoyaltyManager", "Failed to get action count: ${response.code}")
                0
            }
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Get action count error: ${e.message}")
            0
        }
    }
    
    private suspend fun getTransactions(userId: String, accessToken: String): List<Transaction> {
        return try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions?user_id=eq.$userId&order=created_at.desc&limit=10")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val body = response.body?.string()
                val transactions = mutableListOf<Transaction>()
                
                if (!body.isNullOrEmpty() && body != "[]") {
                    val array = org.json.JSONArray(body)
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        transactions.add(
                            Transaction(
                                id = obj.getString("id"),
                                action = obj.optString("action_type", "unknown"),
                                type = obj.optString("transaction_type", "earned"),
                                points = obj.optInt("points", 0),
                                createdAt = obj.getString("created_at"),
                                reason = obj.optString("description")
                            )
                        )
                    }
                }
                
                transactions
            } else {
                Log.w("SupabaseLoyaltyManager", "Failed to get transactions: ${response.code}")
                emptyList()
            }
        } catch (e: Exception) {
            Log.e("SupabaseLoyaltyManager", "Get transactions error: ${e.message}")
            emptyList()
        }
    }
}

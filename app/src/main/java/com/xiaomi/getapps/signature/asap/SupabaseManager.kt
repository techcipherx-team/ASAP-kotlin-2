package com.xiaomi.getapps.signature.asap

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray

// You should have a data class Brand defined somewhere in your project:
// data class Brand(...)

object SupabaseManager {

    private const val SUPABASE_URL = "https://locqywbjjgqsbeewilip.supabase.co"
    private const val SUPABASE_ANON_KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqamdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjQzODQ2NTMsImV4cCI6MjA3OTk2MDY1M30.2ygHpYUD78l8QnhGBGD5XQBTp_7REdkIUIO7RcbMFIg"

    private const val PREFS_NAME = "supabase_auth"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_USER_EMAIL = "user_email"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private lateinit var sharedPrefs: SharedPreferences

    fun initialize(context: Context) {
        sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getAccessToken(): String? =
        if (::sharedPrefs.isInitialized) sharedPrefs.getString(KEY_ACCESS_TOKEN, null) else null

    fun saveUserSession(accessToken: String, email: String) {
        if (::sharedPrefs.isInitialized) {
            sharedPrefs.edit()
                .putString(KEY_ACCESS_TOKEN, accessToken)
                .putString(KEY_USER_EMAIL, email)
                .apply()
        }
    }

    fun clearUserSession() {
        if (::sharedPrefs.isInitialized) {
            sharedPrefs.edit().clear().apply()
        }
    }

    // 🔹 Sign Up
    suspend fun signUp(email: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("email", email)
                put("password", password)
            }

            val requestBody = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$SUPABASE_URL/auth/v1/signup")
                .post(requestBody)
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $SUPABASE_ANON_KEY")
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()
            Log.d("SupabaseManager", "Signup response: ${response.code}, body: ${responseBody?.take(200)}")

            if (response.isSuccessful) {
                if (responseBody != null) {
                    val responseJson = JSONObject(responseBody)
                    if (responseJson.has("access_token")) {
                        saveUserSession(responseJson.getString("access_token"), email)
                        upsertUser(email.substringBefore('@'), email)
                        Result.success(Unit)
                    } else {
                        // User created but email verification required
                        upsertUser(email.substringBefore('@'), email)
                        Result.success(Unit)
                    }
                } else {
                    upsertUser(email.substringBefore('@'), email)
                    Result.success(Unit)
                }
            } else {
                val errorMsg = try {
                    val errorJson = JSONObject(responseBody ?: "{}")
                    errorJson.optString("error_description",
                        errorJson.optString("message", response.message))
                } catch (_: Exception) { response.message }
                Log.e("SupabaseManager", "Signup failed: $errorMsg")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Signup exception: ${e.message}", e)
            Result.failure(e)
        }
    }


    // 🔹 Sign In
    suspend fun signIn(email: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("email", email)
                put("password", password)
            }

            val requestBody = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$SUPABASE_URL/auth/v1/token?grant_type=password")
                .post(requestBody)
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $SUPABASE_ANON_KEY")
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()
            Log.d("SupabaseManager", "Signin response: ${response.code}, body: ${responseBody?.take(200)}")

            if (response.isSuccessful) {
                if (responseBody != null) {
                    val responseJson = JSONObject(responseBody)
                    if (responseJson.has("access_token")) {
                        saveUserSession(responseJson.getString("access_token"), email)
                        upsertUser(email.substringBefore('@'), email)
                        Result.success(Unit)
                    } else {
                        Log.e("SupabaseManager", "No access token in response")
                        Result.failure(Exception("Invalid credentials"))
                    }
                } else {
                    Log.e("SupabaseManager", "Empty response body")
                    Result.failure(Exception("Invalid credentials"))
                }
            } else {
                val errorMsg = try {
                    val errorJson = JSONObject(responseBody ?: "{}")
                    errorJson.optString("error_description",
                        errorJson.optString("message", response.message))
                } catch (_: Exception) { response.message }
                Log.e("SupabaseManager", "Signin failed: $errorMsg")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Signin exception: ${e.message}", e)
            Result.failure(e)
        }
    }

    // 🔹 Sign Out
    suspend fun signOut(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val accessToken = getAccessToken()
            clearUserSession()

            if (accessToken != null) {
                val request = Request.Builder()
                    .url("$SUPABASE_URL/auth/v1/logout")
                    .post("".toRequestBody())
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .build()

                client.newCall(request).execute()
            }

            Result.success(Unit)
        } catch (e: Exception) {
            clearUserSession()
            Result.success(Unit)
        }
    }

    // 🔹 Google Sign-In (ID token exchange)
    suspend fun signInWithGoogle(idToken: String, clientId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            Log.d("SupabaseManager", "Attempting Google sign-in with Supabase using id_token")

            val json = JSONObject().apply {
                put("provider", "google")
                put("id_token", idToken)
                put("client_id", clientId)
            }

            val requestBody = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$SUPABASE_URL/auth/v1/token?grant_type=id_token")
                .post(requestBody)
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            Log.d("SupabaseManager", "Response code: ${response.code}, body: ${responseBody?.take(200)}")

            if (response.isSuccessful && responseBody != null) {
                val responseJson = JSONObject(responseBody)
                val accessToken = responseJson.optString("access_token", null)
                if (accessToken != null) {
                    val email = responseJson.optJSONObject("user")?.optString("email", "") ?: ""
                    Log.d("SupabaseManager", "Successfully authenticated with Google")
                    saveUserSession(accessToken, email)
                    upsertUser(email.substringBefore('@'), email)
                    Result.success(Unit)
                } else {
                    Log.e("SupabaseManager", "No access token in response: $responseBody")
                    Result.failure(Exception("Google sign-in failed: No access token received"))
                }
            } else {
                val errorBody = responseBody ?: "null"
                Log.e("SupabaseManager", "Google sign-in failed: ${response.code} - $errorBody")
                val message = try {
                    val errorJson = JSONObject(errorBody)
                    errorJson.optString("error_description", errorJson.optString("message", response.message))
                } catch (_: Exception) { response.message }
                Result.failure(Exception("Google sign-in failed: $message"))
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Google sign-in exception: ${e.message}", e)
            Result.failure(e)
        }
    }

    // 🔹 Session Helpers
    fun isUserSignedIn(): Boolean = ::sharedPrefs.isInitialized && getAccessToken() != null
    fun getCurrentUserEmail(): String? = sharedPrefs.getString(KEY_USER_EMAIL, null)

    // Data class to represent a user action
    data class UserAction(
        val id: String = "",
        val userId: String,
        val actionType: String,
        val actionData: String = "{}",
        val createdAt: String = ""
    )

    // Data class to represent a loyalty transaction
    data class LoyaltyTransaction(
        val id: String = "",
        val userId: String,
        val transactionType: String, // "credit" or "debit"
        val reason: String? = null,
        val actionId: String? = null,
        val pointsUsed: Int,
        val createdAt: String = ""
    )

    // Data class to represent user loyalty stats
    data class UserLoyaltyStats(
        val totalPoints: Int,
        val emailPoints: Int,
        val emailCount: Int,
        val emailThreshold: Int,
        val emailsUntilNextPoint: Int
    )

    suspend fun processLoyaltyPoints(actionType: String): Result<UserLoyaltyStats> = withContext(Dispatchers.IO) {
        try {
            val email = getCurrentUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))
            val payload = JSONObject().apply {
                put("p_email", email)
                put("p_action_type", actionType)
            }
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/increment_action_and_award_points_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (!resp.isSuccessful || body == null) return@withContext Result.failure(Exception("Failed to process loyalty points"))
            val summaryReqPayload = JSONObject().apply { put("p_email", email) }
            val sreq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(summaryReqPayload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val sresp = client.newCall(sreq).execute()
            val sbody = sresp.body?.string()
            if (sresp.isSuccessful && sbody != null) {
                val obj = JSONObject(sbody)
                val stats = UserLoyaltyStats(
                    totalPoints = obj.optInt("total_points", 0),
                    emailPoints = obj.optInt("email_points_earned", 0),
                    emailCount = obj.optInt("email_count", 0),
                    emailThreshold = obj.optInt("email_threshold", 10),
                    emailsUntilNextPoint = obj.optInt("emails_until_next_point", 10)
                )
                Result.success(stats)
            } else {
                Result.failure(Exception("Failed to fetch loyalty summary"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Get action ID by name
    private suspend fun getActionId(actionName: String): String? {
        return try {
            val accessToken = getAccessToken() ?: return null
            val enc = java.net.URLEncoder.encode(actionName, "UTF-8")
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_actions?action_name=eq.$enc&select=id")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            
            if (response.isSuccessful && body != null) {
                val arr = JSONArray(body)
                if (arr.length() > 0) {
                    // Return ID as text to handle both uuid and bigint
                    arr.getJSONObject(0).getString("id")
                } else null
            } else null
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get action ID exception: ${e.message}")
            null
        }
    }

    // Get threshold for action
    private suspend fun getThresholdForAction(actionType: String): Int? {
        try {
            val accessToken = getAccessToken() ?: return null
            val encAction = java.net.URLEncoder.encode(actionType, "UTF-8")
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_thresholds?action_type=eq.$encAction&select=threshold_count,points_awarded")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (response.isSuccessful && body != null) {
                val arr = JSONArray(body)
                if (arr.length() > 0) return arr.getJSONObject(0).optInt("threshold_count", 0)
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get threshold exception: ${e.message}")
        }
        return null
    }

    // Get action counter
    private suspend fun getActionCounter(userId: String, actionType: String): Int? {
        try {
            val accessToken = getAccessToken() ?: return null
            val payload = JSONObject().apply { put("p_email", userId) }
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && body != null) return JSONObject(body).optInt("email_count", 0)
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get counter exception: ${e.message}")
        }
        return null
    }

    // Update action counter
    private suspend fun updateActionCounter(userId: String, actionType: String, count: Int) {
        try {
            val accessToken = getAccessToken() ?: return
            val encUserId = java.net.URLEncoder.encode(userId, "UTF-8")

            // Try updating existing row first
            run {
                val patchJson = JSONObject().apply { put("count", count) }
                val patchReq = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$encUserId&action=eq.$actionType")
                    .patch(patchJson.toString().toRequestBody("application/json".toMediaType()))
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Prefer", "return=minimal")
                    .build()
                val patchResp = client.newCall(patchReq).execute()
                if (patchResp.isSuccessful) {
                    Log.d("SupabaseManager", "Counter patched: ${patchResp.code}")
                    return
                }
            }

            // Fallback to upsert
            val upsertJson = JSONObject().apply {
                put("user_id", userId)
                put("action", actionType)
                put("count", count)
            }
            val postReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?on_conflict=user_id,action")
                .post(upsertJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
                .build()
            val postResp = client.newCall(postReq).execute()
            Log.d("SupabaseManager", "Counter upserted: ${postResp.code}")
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Update counter exception: ${e.message}")
        }
    }

    // Award loyalty points
    private suspend fun awardLoyaltyPoints(userId: String, actionType: String, points: Int) {
        try {
            val accessToken = getAccessToken() ?: return
            
            // Create transaction record
            val transactionJson = JSONObject().apply {
                put("user_id", userId)
                put("type", "credit")
                put("action", actionType)
                put("points", points)
                put("points_used", points)
            }

            val transactionBody = transactionJson.toString().toRequestBody("application/json".toMediaType())
            val transactionRequest = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions")
                .post(transactionBody)
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()

            val transactionResponse = client.newCall(transactionRequest).execute()
            Log.d("SupabaseManager", "Transaction response: ${transactionResponse.code}")

            // Update total points
            updateTotalLoyaltyPoints(userId, points)
            
            // Update action-specific points
            updateLoyaltyPointsByAction(userId, actionType, points)
            
            Log.d("SupabaseManager", "Awarded $points loyalty points to user $userId")
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Award points exception: ${e.message}")
        }
    }

    // Update total loyalty points
    private suspend fun updateTotalLoyaltyPoints(userId: String, pointsToAdd: Int) {
        try {
            val accessToken = getAccessToken() ?: return
            
            // Get current total
            val currentTotal = getTotalLoyaltyPoints(userId) ?: 0
            val newTotal = currentTotal + pointsToAdd
            
            val encUserId = java.net.URLEncoder.encode(userId, "UTF-8")
            val patchJson = JSONObject().apply { put("total_points", newTotal) }
            val patchReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$encUserId")
                .patch(patchJson.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val patchResp = client.newCall(patchReq).execute()
            if (!patchResp.isSuccessful) {
                val postJson = JSONObject().apply {
                    put("user_id", userId)
                    put("total_points", newTotal)
                }
                val postReq = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/total_loyalty_points")
                    .post(postJson.toString().toRequestBody("application/json".toMediaType()))
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Prefer", "return=minimal")
                    .build()
                val postResp = client.newCall(postReq).execute()
                Log.d("SupabaseManager", "Insert total points response: ${postResp.code}")
            } else {
                Log.d("SupabaseManager", "Patch total points response: ${patchResp.code}")
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Update total points exception: ${e.message}")
        }
    }

    // Get total loyalty points
    private suspend fun getTotalLoyaltyPoints(userId: String): Int? {
        try {
            val accessToken = getAccessToken() ?: return null
            val payload = JSONObject().apply { put("p_email", userId) }
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && body != null) return JSONObject(body).optInt("total_points", 0)
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get total points exception: ${e.message}")
        }
        return null
    }

    // Update loyalty points by action
    private suspend fun updateLoyaltyPointsByAction(userId: String, actionType: String, pointsToAdd: Int) {
        try {
            val accessToken = getAccessToken() ?: return
            
            // Get current points for this action
            val currentPoints = getLoyaltyPointsByAction(userId, actionType) ?: 0
            val newPoints = currentPoints + pointsToAdd
            
            val json = JSONObject().apply {
                put("user_id", userId)
                put("action", actionType)
                put("points", newPoints)
            }

            val encUserId = java.net.URLEncoder.encode(userId, "UTF-8")
            val patchReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_points_by_action?user_id=eq.$encUserId&action=eq.$actionType")
                .patch(json.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()
            val patchResp = client.newCall(patchReq).execute()
            if (patchResp.isSuccessful) {
                Log.d("SupabaseManager", "Patch action points response: ${patchResp.code}")
            } else {
                val postReq = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/loyalty_points_by_action")
                    .post(json.toString().toRequestBody("application/json".toMediaType()))
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Prefer", "return=minimal")
                    .build()
                val postResp = client.newCall(postReq).execute()
                if (postResp.isSuccessful) {
                    Log.d("SupabaseManager", "Insert action points response: ${postResp.code}")
                } else {
                // Fallback for legacy column name 'loyalty_points'
                val legacy = JSONObject().apply {
                    put("user_id", userId)
                    put("action", actionType)
                    put("loyalty_points", newPoints)
                }
                val legacyPatchReq = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/loyalty_points_by_action?user_id=eq.$encUserId&action=eq.$actionType")
                    .patch(legacy.toString().toRequestBody("application/json".toMediaType()))
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Prefer", "return=minimal")
                    .build()
                val legacyPatchResp = client.newCall(legacyPatchReq).execute()
                if (!legacyPatchResp.isSuccessful) {
                    val legacyPostReq = Request.Builder()
                        .url("$SUPABASE_URL/rest/v1/loyalty_points_by_action")
                        .post(legacy.toString().toRequestBody("application/json".toMediaType()))
                        .addHeader("apikey", SUPABASE_ANON_KEY)
                        .addHeader("Authorization", "Bearer $accessToken")
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Prefer", "return=minimal")
                        .build()
                    val legacyPostResp = client.newCall(legacyPostReq).execute()
                    Log.d("SupabaseManager", "Insert action points (legacy) response: ${legacyPostResp.code}")
                } else {
                    Log.d("SupabaseManager", "Patch action points (legacy) response: ${legacyPatchResp.code}")
                }
            }
        }
        }
        catch (e: Exception) {
            Log.e("SupabaseManager", "Update action points exception: ${e.message}")
        }
    }

    // Get loyalty points by action
    private suspend fun getLoyaltyPointsByAction(userId: String, actionType: String): Int? {
        try {
            val accessToken = getAccessToken() ?: return null
            val payload = JSONObject().apply { put("p_email", userId) }
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && body != null) return JSONObject(body).optInt("email_points_earned", 0)
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get action points exception: ${e.message}")
        }
        return null
    }

    // Get user loyalty stats
    suspend fun getUserLoyaltyStats(userId: String): UserLoyaltyStats {
        try {
            val accessToken = getAccessToken() ?: throw Exception("No access token")
            val payload = JSONObject().apply { put("p_email", userId) }
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && body != null) {
                val obj = JSONObject(body)
                val emailThreshold = obj.optInt("email_threshold", 10)
                val emailCount = obj.optInt("email_count", 0)
                val remainder = emailCount % emailThreshold
                val emailsUntilNextPoint = if (remainder == 0) emailThreshold else emailThreshold - remainder
                return UserLoyaltyStats(
                    totalPoints = obj.optInt("total_points", 0),
                    emailPoints = obj.optInt("email_points_earned", 0),
                    emailCount = emailCount,
                    emailThreshold = emailThreshold,
                    emailsUntilNextPoint = emailsUntilNextPoint
                )
            }
            return UserLoyaltyStats(0, 0, 0, 10, 10)
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get loyalty stats exception: ${e.message}")
            return UserLoyaltyStats(0, 0, 0, 10, 10)
        }
    }

    // Get loyalty transactions for user
    suspend fun getLoyaltyTransactions(userId: String, limit: Int = 10): Result<List<LoyaltyTransaction>> = withContext(Dispatchers.IO) {
        try {
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))
            val encUserId = java.net.URLEncoder.encode(userId, "UTF-8")
            
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions?user_id=eq.$encUserId&order=created_at.desc&limit=$limit")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            
            if (response.isSuccessful && body != null) {
                val arr = JSONArray(body)
                val transactions = mutableListOf<LoyaltyTransaction>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    transactions.add(
                        LoyaltyTransaction(
                            id = obj.getString("id"),
                            userId = obj.getString("user_id"),
                            transactionType = obj.optString("type", obj.optString("transaction_type", "")),
                            reason = obj.optString("reason", null),
                            actionId = obj.optString("action", null),
                            pointsUsed = obj.getInt("points_used"),
                            createdAt = obj.getString("created_at")
                        )
                    )
                }
                Result.success(transactions)
            } else {
                Result.failure(Exception("Failed to fetch transactions"))
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Get transactions exception: ${e.message}")
            Result.failure(e)
        }
    }

    // Track a new action
    suspend fun trackAction(actionType: String, actionData: String = "{}"): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val userId = getCurrentUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))
            
            Log.d("SupabaseManager", "Tracking action: $actionType for user: $userId")
            
            val json = JSONObject().apply {
                put("user_id", userId)
                put("action_type", actionType)
                put("action_data", actionData)
            }
            val requestBody = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/user_actions")
                .post(requestBody)
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()
            
            Log.d("SupabaseManager", "Track action response: ${response.code}, body: $responseBody")
            
            if (response.isSuccessful) {
                Result.success(Unit)
            } else {
                if (responseBody?.contains("Could not find the table") == true) {
                    Result.failure(Exception("Table does not exist. Please run the SQL script in Supabase dashboard."))
                } else {
                    Result.failure(Exception("Failed to track action: ${response.message}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Get action count for a user
    suspend fun getUserActionCount(userId: String, actionType: String? = null): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))

            val base = "$SUPABASE_URL/rest/v1/user_actions"
            val url = if (actionType != null) {
                "$base?user_id=eq.$userId&action_type=eq.$actionType&select=id"
            } else {
                "$base?user_id=eq.$userId&select=id"
            }

            val request = Request.Builder()
                .url(url)
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Prefer", "count=exact")
                .build()

            val response = client.newCall(request).execute()
            val contentRange = response.header("Content-Range")

            if (response.isSuccessful) {
                val total = try {
                    val parts = (contentRange ?: "0-0/0").split("/")
                    parts.last().trim().toInt()
                } catch (_: Exception) { 0 }
                Result.success(total)
            } else {
                Result.failure(Exception("Failed to get action count: ${response.message}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    

    // 🔹 Fetch All Brands
    suspend fun fetchBrands(): Result<List<Brand>> = withContext(Dispatchers.IO) {
        try {
            val url = "$SUPABASE_URL/rest/v1/Live%20Brands?select=*"
            val request = Request.Builder()
                .url(url)
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $SUPABASE_ANON_KEY")
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            if (response.isSuccessful && responseBody != null) {
                val jsonArray = JSONArray(responseBody)
                val brands = mutableListOf<Brand>()
                for (i in 0 until jsonArray.length()) {
                    val brandJson = jsonArray.getJSONObject(i)
                    brands.add(
                        Brand(
                            id = i + 1,
                            name = brandJson.optString("brand", ""),
                            email = brandJson.optString("email", ""),
                            instagram = brandJson.optString("instagram", ""),
                            website = brandJson.optString("website", ""),
                            category = brandJson.optString("category", "Most Popular"),
                            logoUrl = brandJson.optString("logo_url", ""),
                            isEnabled = brandJson.optBoolean("is_enabled", true),
                            isPopular = brandJson.optBoolean("is_popular", false),
                            placeNumber = brandJson.optInt("place_number", 0),
                            isFavorite = false
                        )
                    )
                }
                Result.success(brands)
            } else {
                Result.failure(Exception("Failed to fetch brands: ${response.message}"))
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Error fetching brands: ${e.message}", e)
            Result.failure(e)
        }
    }

    // 🔹 Fetch Brands by Category
    suspend fun fetchBrandsByCategory(category: String): Result<List<Brand>> = withContext(Dispatchers.IO) {
        try {
            val encodedCategory = java.net.URLEncoder.encode(category, "UTF-8")
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/Live%20Brands?select=*&category=eq.$encodedCategory")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $SUPABASE_ANON_KEY")
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            if (response.isSuccessful && responseBody != null) {
                val jsonArray = JSONArray(responseBody)
                val brands = mutableListOf<Brand>()
                for (i in 0 until jsonArray.length()) {
                    val brandJson = jsonArray.getJSONObject(i)
                    brands.add(
                        Brand(
                            id = brandJson.optInt("id", 0),
                            name = brandJson.optString("brand", ""),
                            email = brandJson.optString("email", ""),
                            instagram = brandJson.optString("instagram", ""),
                            website = brandJson.optString("website", ""),
                            category = brandJson.optString("category", "Most Popular"),
                            logoUrl = brandJson.optString("logo_url", ""),
                            isEnabled = brandJson.optBoolean("is_enabled", true),
                            isPopular = brandJson.optBoolean("is_popular", false),
                            placeNumber = brandJson.optInt("place_number", 0),
                            isFavorite = false
                        )
                    )
                }
                Result.success(brands)
            } else {
                Result.failure(Exception("Failed to fetch brands by category: ${response.message}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // 🔹 Fetch Favorite Brands
    suspend fun fetchFavoriteBrands(userId: String): Result<List<Brand>> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/Favourites?select=*,Live%20Brands(*)&user_id=eq.$userId")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $SUPABASE_ANON_KEY")
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            if (response.isSuccessful && responseBody != null) {
                val jsonArray = JSONArray(responseBody)
                val brands = mutableListOf<Brand>()

                for (i in 0 until jsonArray.length()) {
                    val favoriteJson = jsonArray.getJSONObject(i)
                    if (favoriteJson.has("Live Brands")) {
                        val brandJson = favoriteJson.getJSONObject("Live Brands")
                        brands.add(
                            Brand(
                                id = brandJson.optInt("id", 0),
                                name = brandJson.optString("brand", ""),
                                email = brandJson.optString("email", ""),
                                instagram = brandJson.optString("instagram", ""),
                                website = brandJson.optString("website", ""),
                                category = brandJson.optString("category", "Most Popular"),
                                logoUrl = brandJson.optString("logo_url", ""),
                                isEnabled = brandJson.optBoolean("is_enabled", true),
                                isPopular = brandJson.optBoolean("is_popular", false),
                                placeNumber = brandJson.optInt("place_number", 0),
                                isFavorite = true
                            )
                        )
                    }
                }

                Result.success(brands)
            } else {
                Result.failure(Exception("Failed to fetch favorite brands: ${response.message}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchAuthUser(): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        try {
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("Not signed in"))
            val request = Request.Builder()
                .url("$SUPABASE_URL/auth/v1/user")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (response.isSuccessful && body != null) {
                val json = JSONObject(body)
                val email = json.optString("email", "")
                val meta = json.optJSONObject("user_metadata")
                val name = meta?.optString("full_name", meta?.optString("name", "")) ?: ""
                Result.success(Pair(name, email))
            } else {
                Result.failure(Exception(response.message))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertUser(name: String, email: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("Not signed in"))
            
            Log.d("SupabaseManager", "Upserting user: name=$name, email=$email")
            
            val payload = JSONObject().apply { put("p_email", email) }
            val request1 = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_or_create_user")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp1 = client.newCall(request1).execute()
            if (resp1.isSuccessful) return@withContext Result.success(Unit)
            val request2 = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_or_create_user_by_email")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val resp2 = client.newCall(request2).execute()
            if (resp2.isSuccessful) Result.success(Unit) else Result.failure(Exception(resp2.body?.string() ?: resp2.message))
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Upsert user exception: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun fetchUserByEmail(email: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        try {
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("Not signed in"))
            
            Log.d("SupabaseManager", "Fetching user by email: $email")
            
            val enc = java.net.URLEncoder.encode(email, "UTF-8")
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/users?select=*&email=eq.$enc&limit=1")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            
            Log.d("SupabaseManager", "Fetch user response: ${response.code}, body: $body")
            
            if (response.isSuccessful && body != null) {
                val arr = JSONArray(body)
                if (arr.length() > 0) {
                    val obj = arr.getJSONObject(0)
                    val name = obj.optString("name", "")
                    val em = obj.optString("email", "")
                    Log.d("SupabaseManager", "User found: name=$name, email=$em")
                    Result.success(Pair(name, em))
                } else {
                    Log.d("SupabaseManager", "User not found for email: $email")
                    Result.failure(Exception("Not found"))
                }
            } else {
                // Check if it's a table not found error
                if (body?.contains("Could not find the relation") == true || 
                    body?.contains("relation \"public.users\" does not exist") == true) {
                    Log.e("SupabaseManager", "users table does not exist. Please create it manually in Supabase dashboard.")
                    Result.failure(Exception("Users table does not exist. Please run the SQL script in Supabase dashboard."))
                } else {
                    Log.e("SupabaseManager", "Failed to fetch user: $body")
                    Result.failure(Exception(body ?: response.message))
                }
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Fetch user exception: ${e.message}", e)
            Result.failure(e)
        }
    }
}

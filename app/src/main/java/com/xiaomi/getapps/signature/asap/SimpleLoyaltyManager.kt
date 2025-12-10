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

class SimpleLoyaltyManager private constructor() {

    companion object {
        private const val TAG = "SimpleLoyaltyManager"

        private const val SUPABASE_URL = "https://locqywbjjgqsbeewilip.supabase.co"
        // Keep your anon key here or better: put in secure storage
        private const val SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqagdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3MzQxMDAzMDEsImV4cCI6MjA0OTY3NjMwMX0.4b5Z8FQzYYL_tM1_I_9d4z3xT-5Q2VnYKlMmJqZJQqY"

        @Volatile
        private var INSTANCE: SimpleLoyaltyManager? = null

        fun getInstance(): SimpleLoyaltyManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SimpleLoyaltyManager().also { INSTANCE = it }
            }
        }

        private lateinit var context: Context

        fun init(context: Context) {
            this.context = context.applicationContext
        }
    }

    private val client = OkHttpClient()

    // --- Data classes ---
    data class LoyaltyData(
        val totalPoints: Int = 0,
        val emailCount: Int = 0,
        val emailPoints: Int = 0,
        val emailThreshold: Int = 10,
        val emailsUntilNextPoint: Int = 0,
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

    // --- Helpers to read stored tokens ---
    private suspend fun getAccessToken(): String? {
        return try {
            val prefs = context.getSharedPreferences("SupabasePrefs", Context.MODE_PRIVATE)
            prefs.getString("accessToken", null)
        } catch (e: Exception) {
            Log.e(TAG, "Error getting access token: ${e.message}")
            null
        }
    }

    // We are now using user UUID (sub), not email, for internal identification
    private suspend fun getCurrentUserId(): String? {
        return try {
            val prefs = context.getSharedPreferences("SupabasePrefs", Context.MODE_PRIVATE)
            // Stored JWT (accessToken) is the primary source; attempt to decode 'sub'
            val accessToken = prefs.getString("accessToken", null)
            if (!accessToken.isNullOrBlank()) {
                val sub = decodeJwtSub(accessToken)
                if (!sub.isNullOrBlank()) return sub
            }
            // Fallback: store userId explicitly in prefs under "userId"
            prefs.getString("userId", null)
        } catch (e: Exception) {
            Log.e(TAG, "Error getting user id: ${e.message}")
            null
        }
    }

    // Decode JWT and extract "sub" claim (user UUID). Returns null on failure.
    private fun decodeJwtSub(jwt: String): String? {
        try {
            val parts = jwt.split(".")
            if (parts.size < 2) return null
            val payload = parts[1]
            // JWT payload is base64url encoded
            val decodedBytes = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val json = String(decodedBytes, StandardCharsets.UTF_8)
            val obj = JSONObject(json)
            return if (obj.has("sub")) obj.getString("sub") else null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode JWT sub: ${e.message}")
            return null
        }
    }

    // --- Public API methods ---

    /**
     * Process email action: track event and increment counter.
     * Uses user UUID (sub) for the action_counter table.
     */
    suspend fun processEmailAction(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val userId = getCurrentUserId() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))

            Log.d(TAG, "Processing email action for userId: $userId")

            // 1. Track the action in user_actions (optional)
            val trackResult = trackAction(userId, "email_sent", accessToken)
            if (!trackResult) {
                // Not fatal — still attempt to increment. But log.
                Log.w(TAG, "Warning: failed to track action in user_actions, continuing to increment counter.")
            }

            // 2. Atomically increment using RPC
            val incrementOk = incrementEmailCount(userId, accessToken)
            if (!incrementOk) {
                return@withContext Result.failure(Exception("Failed to increment email count"))
            }

            // 3. Fetch updated stats
            val stats = getLoyaltyData(userId, accessToken)
            Result.success(stats)
        } catch (e: Exception) {
            Log.e(TAG, "Process email action error: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Get current loyalty data for the logged in user.
     */
    suspend fun getLoyaltyData(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val userId = getCurrentUserId() ?: return@withContext Result.failure(Exception("User not logged in"))
            val accessToken = getAccessToken() ?: return@withContext Result.failure(Exception("No access token"))

            val stats = getLoyaltyData(userId, accessToken)
            Result.success(stats)
        } catch (e: Exception) {
            Log.e(TAG, "Get loyalty data error: ${e.message}", e)
            Result.failure(e)
        }
    }

    // --- Internal methods ---

    private suspend fun getLoyaltyData(userId: String, accessToken: String): LoyaltyData = withContext(Dispatchers.IO) {
        val totalPoints = getTotalPoints(userId, accessToken)
        val emailCount = getEmailCount(userId, accessToken)
        val transactions = getTransactions(userId, accessToken)
        val emailThreshold = 10
        val emailPoints = emailCount / emailThreshold
        val emailsUntilNextPoint = emailThreshold - (emailCount % emailThreshold)

        LoyaltyData(
            totalPoints = totalPoints,
            emailCount = emailCount,
            emailPoints = emailPoints,
            emailThreshold = emailThreshold,
            emailsUntilNextPoint = emailsUntilNextPoint,
            transactions = transactions
        )
    }

    /**
     * Calls the RPC to increment the email count (action = 1) for this user UUID.
     */
    private suspend fun incrementEmailCount(userId: String, accessToken: String): Boolean = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Attempting to increment email count for userId: $userId")

            val payload = JSONObject().apply {
                put("p_user_id", userId) // rpc param name from SQL
            }
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/increment_email_count")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                // Prefer header optional — RPC returns scalar; Supabase returns JSON array for RPC results
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            Log.d(TAG, "RPC response code: ${response.code}, body: $body")

            if (!response.isSuccessful) {
                Log.e(TAG, "RPC increment failed: ${response.code} ${response.message}")
                return@withContext false
            }

            // Supabase RPC returns JSON like: [ <value> ] or { "increment_email_count": <value> } depending
            // We attempt parsing both cases reasonably:
            if (body != null) {
                try {
                    val trimmed = body.trim()
                    if (trimmed.startsWith("[")) {
                        val arr = JSONArray(trimmed)
                        if (arr.length() > 0) {
                            // Could be integer or object; handle object or scalar
                            val first = arr.get(0)
                            when (first) {
                                is Int, is Long -> {
                                    Log.d(TAG, "New count (scalar): $first")
                                }
                                is JSONObject -> {
                                    Log.d(TAG, "New count object: $first")
                                }
                            }
                        }
                    } else if (trimmed.startsWith("{")) {
                        val obj = JSONObject(trimmed)
                        Log.d(TAG, "RPC returned object: $obj")
                    } else {
                        Log.d(TAG, "RPC returned: $trimmed")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't parse RPC body: ${e.message}")
                }
            }

            true
        } catch (e: Exception) {
            Log.e(TAG, "Increment email count error: ${e.message}", e)
            false
        }
    }

    /**
     * Get email count from action_counter table for user UUID and action = 1
     */
    private suspend fun getEmailCount(userId: String, accessToken: String): Int = withContext(Dispatchers.IO) {
        try {
            // Note: no URL encoding necessary for UUID but safe to leave it in
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/action_counter?user_id=eq.$userId&action=eq.1&select=count")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            Log.d(TAG, "Get email count response code: ${response.code}, body: $body")

            if (!response.isSuccessful) {
                Log.w(TAG, "getEmailCount failed: ${response.code} ${response.message}")
                return@withContext 0
            }

            if (body != null) {
                val arr = JSONArray(body)
                if (arr.length() > 0) {
                    val obj = arr.getJSONObject(0)
                    return@withContext obj.optInt("count", 0)
                }
            }
            0
        } catch (e: Exception) {
            Log.e(TAG, "Get email count error: ${e.message}", e)
            0
        }
    }

    /**
     * Get total points (calls a view or endpoint you already had configured).
     * Adjust the endpoint name if needed.
     */
    private suspend fun getTotalPoints(userId: String, accessToken: String): Int = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/total_loyalty_points?user_id=eq.$userId&select=total_points")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (!response.isSuccessful || body.isNullOrBlank()) return@withContext 0
            val arr = JSONArray(body)
            if (arr.length() > 0) {
                return@withContext arr.getJSONObject(0).optInt("total_points", 0)
            }
            0
        } catch (e: Exception) {
            Log.e(TAG, "Get total points error: ${e.message}", e)
            0
        }
    }

    private suspend fun getTransactions(userId: String, accessToken: String): List<Transaction> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions?user_id=eq.$userId&order=created_at.desc&limit=10")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (!response.isSuccessful || body.isNullOrBlank()) return@withContext emptyList()

            val arr = JSONArray(body)
            val list = mutableListOf<Transaction>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Transaction(
                        id = o.optString("id"),
                        action = o.optString("action", "unknown"),
                        type = o.optString("type", "credit"),
                        points = o.optInt("points", 0),
                        createdAt = o.optString("created_at", ""),
                        reason = o.optString("reason", null)
                    )
                )
            }
            list
        } catch (e: Exception) {
            Log.e(TAG, "Get transactions error: ${e.message}", e)
            emptyList()
        }
    }

    /**
     * Track an action row in user_actions table. Note: this uses user UUID (user_id)
     * If your user_actions expects email instead, adapt accordingly.
     */
    private suspend fun trackAction(userId: String, actionType: String, accessToken: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("user_id", userId)
                put("action_type", actionType)
                put("action_data", JSONObject())
            }
            val request = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/user_actions")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .build()

            val response = client.newCall(request).execute()
            val ok = response.isSuccessful
            if (!ok) {
                Log.e(TAG, "trackAction failed: ${response.code} ${response.message}")
            }
            ok
        } catch (e: Exception) {
            Log.e(TAG, "Track action error: ${e.message}", e)
            false
        }
    }
}

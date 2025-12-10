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

/**
 * Hybrid Loyalty Manager - Uses Supabase when available, falls back to local storage
 */
class HybridLoyaltyManager private constructor() {
    
    companion object {
        private const val SUPABASE_URL = "https://locqywbjjgqsbeewilip.supabase.co"
        private const val SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqamdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjQzODQ2NTMsImV4cCI6MjA3OTk2MDY1M30.2ygHpYUD78l8QnhGBGD5XQBTp_7REdkIUIO7RcbMFIg"
        
        @Volatile
        private var INSTANCE: HybridLoyaltyManager? = null
        
        fun getInstance(): HybridLoyaltyManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: HybridLoyaltyManager().also { INSTANCE = it }
            }
        }
        
        private lateinit var context: Context
        private lateinit var localPrefs: SharedPreferences
        
        fun init(context: Context) {
            this.context = context.applicationContext
            this.localPrefs = context.getSharedPreferences("HybridLoyaltyPrefs", Context.MODE_PRIVATE)
        }
    }
    
    private val client = OkHttpClient()
    
    // Data classes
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
    
    private suspend fun getAccessToken(): String? {
        return try {
            val prefs = context.getSharedPreferences("supabase_auth", Context.MODE_PRIVATE)
            prefs.getString("access_token", null)
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Error getting access token: ${e.message}")
            null
        }
    }
    
    private suspend fun getCurrentUserEmail(): String? {
        return try {
            val prefs = context.getSharedPreferences("supabase_auth", Context.MODE_PRIVATE)
            prefs.getString("user_email", null)
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Error getting user email: ${e.message}")
            null
        }
    }
    
    /**
     * Process email action with hybrid approach
     */
    suspend fun processEmailAction(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val email = getCurrentUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            
            Log.d("HybridLoyaltyManager", "Processing email action for: $email")
            
            // Always update local storage first (guaranteed to work)
            val currentEmailCount = localPrefs.getInt("email_count_$email", 0)
            val newEmailCount = currentEmailCount + 1
            val newPoints = newEmailCount / 10 // 1 point per 10 emails
            
            // Save to local storage
            localPrefs.edit().apply {
                putInt("email_count_$email", newEmailCount)
                putInt("total_points_$email", newPoints)
                apply()
            }
            
            Log.d("HybridLoyaltyManager", "Updated local storage: emailCount=$newEmailCount, points=$newPoints")
            
            // Try to sync to Supabase (but don't fail if it doesn't work)
            val accessToken = getAccessToken()
            var supabaseSyncSuccess = false
            
            if (accessToken != null) {
                try {
                    supabaseSyncSuccess = trackActionInSupabase(email, "email_sent", accessToken)
                    if (supabaseSyncSuccess) {
                        Log.d("HybridLoyaltyManager", "Successfully synced to Supabase")
                        
                        // After successful sync, fetch fresh data from Supabase
                        val freshData = getSupabaseData(email, accessToken)
                        if (freshData != null) {
                            Log.d("HybridLoyaltyManager", "Fetched fresh data from Supabase: $freshData")
                            // Update local storage with fresh data
                            updateLocalStorage(email, freshData)
                            return@withContext Result.success(freshData)
                        }
                    } else {
                        Log.w("HybridLoyaltyManager", "Failed to sync to Supabase, using local data")
                    }
                } catch (e: Exception) {
                    Log.w("HybridLoyaltyManager", "Supabase sync failed: ${e.message}")
                }
            } else {
                Log.w("HybridLoyaltyManager", "No access token, using local storage only")
            }
            
            // If Supabase sync failed or no fresh data, use local data
            val localData = getLocalData(email)
            Log.d("HybridLoyaltyManager", "Email action completed. Using local data: $localData")
            Result.success(localData)
            
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Process email action error: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    /**
     * Get loyalty data with hybrid approach - always tries Supabase first when available
     */
    suspend fun getLoyaltyData(): Result<LoyaltyData> = withContext(Dispatchers.IO) {
        try {
            val email = getCurrentUserEmail() ?: return@withContext Result.failure(Exception("User not logged in"))
            
            Log.d("HybridLoyaltyManager", "Fetching loyalty data for: $email")
            
            // Always try to get from Supabase first when we have a token
            val accessToken = getAccessToken()
            var supabaseData: LoyaltyData? = null
            
            if (accessToken != null) {
                try {
                    supabaseData = getSupabaseData(email, accessToken)
                    if (supabaseData != null) {
                        Log.d("HybridLoyaltyManager", "Successfully fetched from Supabase: $supabaseData")
                        // Also update local storage to keep in sync
                        updateLocalStorage(email, supabaseData)
                        return@withContext Result.success(supabaseData)
                    }
                } catch (e: Exception) {
                    Log.w("HybridLoyaltyManager", "Failed to fetch from Supabase: ${e.message}")
                }
            } else {
                Log.w("HybridLoyaltyManager", "No access token, using local storage only")
            }
            
            // Fallback to local data
            val data = getLocalData(email)
            Log.d("HybridLoyaltyManager", "Using local data: $data")
            Result.success(data)
            
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Get loyalty data error: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    private fun updateLocalStorage(email: String, data: LoyaltyData) {
        try {
            localPrefs.edit().apply {
                putInt("email_count_$email", data.emailCount)
                putInt("total_points_$email", data.totalPoints)
                apply()
            }
            Log.d("HybridLoyaltyManager", "Updated local storage with Supabase data")
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Failed to update local storage: ${e.message}")
        }
    }
    
    private suspend fun trackActionInSupabase(email: String, action: String, accessToken: String): Boolean {
        return try {
            val json = JSONObject().apply {
                put("user_id", email)
                put("action_type", action)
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
            Log.d("HybridLoyaltyManager", "Supabase track action response: ${response.code}")
            
            response.isSuccessful
            
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Supabase track action error: ${e.message}")
            false
        }
    }

    private suspend fun getSupabaseData(email: String, accessToken: String): LoyaltyData? {
        return try {
            val summaryPayload = JSONObject().apply { put("p_email", email) }
            val summaryReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/rpc/get_user_loyalty_summary_by_email")
                .post(summaryPayload.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .build()
            val summaryResp = client.newCall(summaryReq).execute()
            if (!summaryResp.isSuccessful) return null
            val summaryBody = summaryResp.body?.string() ?: return null
            val obj = JSONObject(summaryBody)
            val totalPoints = obj.optInt("total_points", 0)
            val emailCount = obj.optInt("email_count", 0)
            val emailThreshold = obj.optInt("email_threshold", 10)
            val emailPoints = obj.optInt("email_points_earned", 0)
            val emailsUntilNextPoint = obj.optInt("emails_until_next_point", emailThreshold)
            val userUuid = getUserIdByEmail(email, accessToken)
            val transactions = if (userUuid != null) fetchTransactions(userUuid, accessToken) else emptyList()
            LoyaltyData(totalPoints, emailCount, emailPoints, emailThreshold, emailsUntilNextPoint, transactions)
        } catch (e: Exception) {
            Log.e("HybridLoyaltyManager", "Get Supabase data error: ${e.message}")
            null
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
        } catch (_: Exception) { null }
    }

    private suspend fun fetchTransactions(userId: String, accessToken: String): List<Transaction> {
        return try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/loyalty_transactions?user_id=eq.$userId&order=created_at.desc&limit=10")
                .get()
                .addHeader("apikey", SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string()
            if (resp.isSuccessful && !body.isNullOrBlank()) {
                val arr = org.json.JSONArray(body)
                val out = mutableListOf<Transaction>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(
                        Transaction(
                            id = o.optString("id"),
                            action = o.optString("action_type", "email_sent"),
                            type = o.optString("transaction_type", "earned"),
                            points = o.optInt("points", 0),
                            createdAt = o.optString("created_at"),
                            reason = o.optString("description", null)
                        )
                    )
                }
                out
            } else emptyList()
        } catch (_: Exception) { emptyList() }
    }
    
    private fun getLocalData(email: String): LoyaltyData {
        val emailCount = localPrefs.getInt("email_count_$email", 0)
        val totalPoints = localPrefs.getInt("total_points_$email", 0)
        val emailThreshold = 10
        val emailPoints = emailCount / emailThreshold
        val emailsUntilNextPoint = emailThreshold - (emailCount % emailThreshold)
        val transactions = emptyList<Transaction>()
        
        return LoyaltyData(
            totalPoints = totalPoints,
            emailCount = emailCount,
            emailPoints = emailPoints,
            emailThreshold = emailThreshold,
            emailsUntilNextPoint = emailsUntilNextPoint,
            transactions = transactions
        )
    }
}

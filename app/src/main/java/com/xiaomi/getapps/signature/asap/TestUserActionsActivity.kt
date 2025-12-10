package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class TestUserActionsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Initialize SupabaseManager if not already initialized
        SupabaseManager.initialize(this)
        
        // Test the user actions functionality
        testUserActions()
    }
    
    private fun testUserActions() {
        lifecycleScope.launch {
            try {
                // Check if user is signed in
                if (!SupabaseManager.isUserSignedIn()) {
                    Log.e("TestUserActions", "User is not signed in. Please sign in first.")
                    return@launch
                }
                
                val userEmail = SupabaseManager.getCurrentUserEmail()
                Log.d("TestUserActions", "Testing with user email: $userEmail")
                
                // Test 1: Track a test action
                val testActionData = """
                {
                    "test": true,
                    "timestamp": ${System.currentTimeMillis()}
                }
                """.trimIndent()
                
                Log.d("TestUserActions", "Tracking test action...")
                val trackResult = SupabaseManager.trackAction("test_action", testActionData)
                if (trackResult.isSuccess) {
                    Log.d("TestUserActions", "Test action tracked successfully")
                } else {
                    Log.e("TestUserActions", "Failed to track test action: ${trackResult.exceptionOrNull()?.message}")
                }
                
                // Test 2: Track an email action
                val emailActionData = """
                {
                    "recipient": "test@example.com",
                    "subject": "Test Email",
                    "brand_name": "Test Brand"
                }
                """.trimIndent()
                
                Log.d("TestUserActions", "Tracking email action...")
                val emailTrackResult = SupabaseManager.trackAction("email_sent", emailActionData)
                if (emailTrackResult.isSuccess) {
                    Log.d("TestUserActions", "Email action tracked successfully")
                } else {
                    Log.e("TestUserActions", "Failed to track email action: ${emailTrackResult.exceptionOrNull()?.message}")
                }
                
                // Test 3: Get total action count
                Log.d("TestUserActions", "Getting total action count...")
                val totalCountResult = SupabaseManager.getUserActionCount(userEmail ?: "")
                if (totalCountResult.isSuccess) {
                    Log.d("TestUserActions", "Total action count: ${totalCountResult.getOrNull()}")
                } else {
                    Log.e("TestUserActions", "Failed to get total action count: ${totalCountResult.exceptionOrNull()?.message}")
                }
                
                // Test 4: Get email action count
                Log.d("TestUserActions", "Getting email action count...")
                val emailCountResult = SupabaseManager.getUserActionCount(userEmail ?: "", "email_sent")
                if (emailCountResult.isSuccess) {
                    Log.d("TestUserActions", "Email action count: ${emailCountResult.getOrNull()}")
                } else {
                    Log.e("TestUserActions", "Failed to get email action count: ${emailCountResult.exceptionOrNull()?.message}")
                }
                
            } catch (e: Exception) {
                Log.e("TestUserActions", "Test failed: ${e.message}", e)
            }
        }
    }
}

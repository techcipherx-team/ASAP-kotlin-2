package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.xiaomi.getapps.signature.asap.databinding.ActivityLoyaltyBinding

/**
 * Simple Loyalty Activity - Minimal implementation that won't crash
 */
class SimpleLoyaltyActivity : AppCompatActivity() {
    
    private lateinit var binding: ActivityLoyaltyBinding
    
    // Simple data storage
    private var emailCount = 0
    private var totalPoints = 0
    
    override fun onCreate(savedInstanceState: Bundle?) {
        try {
            super.onCreate(savedInstanceState)
            
            makeFullScreen()
            binding = ActivityLoyaltyBinding.inflate(layoutInflater)
            setContentView(binding.root)
            
            setupClickListeners()
            loadInitialData()
            updateUI()
            
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Crash in onCreate: ${e.message}", e)
            Toast.makeText(this, "Error loading loyalty page", Toast.LENGTH_LONG).show()
            finish()
        }
    }
    
    private fun setupClickListeners() {
        try {
            binding.btnBack.setOnClickListener { finish() }
            binding.btnRefresh.setOnClickListener { 
                Toast.makeText(this, "Refreshing...", Toast.LENGTH_SHORT).show()
                updateUI()
            }
            binding.btnTestEmail.setOnClickListener {
                simulateEmailAction()
            }
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Error setting up click listeners: ${e.message}")
        }
    }
    
    private fun loadInitialData() {
        try {
            // Load from SharedPreferences
            val prefs = getSharedPreferences("LoyaltyPrefs", MODE_PRIVATE)
            emailCount = prefs.getInt("email_count", 0)
            totalPoints = prefs.getInt("total_points", 0)
            
            Log.d("SimpleLoyaltyActivity", "Loaded data: emailCount=$emailCount, totalPoints=$totalPoints")
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Error loading data: ${e.message}")
            emailCount = 0
            totalPoints = 0
        }
    }
    
    private fun simulateEmailAction() {
        lifecycleScope.launch {
            try {
                binding.btnTestEmail.isEnabled = false
                binding.btnTestEmail.text = "Processing..."
                
                // Update counters
                emailCount++
                if (emailCount % 10 == 0) {
                    totalPoints++
                }
                
                // Save to SharedPreferences
                saveData()
                
                // Update UI
                updateUI()
                
                Toast.makeText(this@SimpleLoyaltyActivity, "Email sent successfully!", Toast.LENGTH_SHORT).show()
                Log.d("SimpleLoyaltyActivity", "Email simulated: emailCount=$emailCount, totalPoints=$totalPoints")
                
            } catch (e: Exception) {
                Log.e("SimpleLoyaltyActivity", "Error simulating email: ${e.message}")
                Toast.makeText(this@SimpleLoyaltyActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                binding.btnTestEmail.isEnabled = true
                binding.btnTestEmail.text = "Simulate Sending Email"
            }
        }
    }
    
    private fun updateUI() {
        try {
            // Update user info
            binding.tvUserName.text = "User"
            binding.tvUserEmail.text = getCurrentUserEmail() ?: "user@example.com"
            
            // Update total points
            binding.tvTotalPoints.text = totalPoints.toString()
            
            // Update user level based on points
            val level = when {
                totalPoints >= 100 -> "Platinum"
                totalPoints >= 50 -> "Gold"
                totalPoints >= 20 -> "Silver"
                else -> "Bronze"
            }
            binding.tvUserLevel.text = level
            
            // Update email progress
            binding.tvEmailCount.text = "Emails Sent: $emailCount"
            val emailPoints = emailCount / 10
            binding.tvEmailPoints.text = "Points from Emails: $emailPoints"
            
            // Update progress bar
            val emailThreshold = 10
            val remainder = emailCount % emailThreshold
            val progress = if (remainder == 0) emailThreshold else remainder
            binding.progressBar?.max = emailThreshold
            binding.progressBar?.progress = progress
            
            val untilNext = if (remainder == 0) emailThreshold else emailThreshold - remainder
            binding.tvProgressText.text = "$untilNext emails to next point"
            
            // Hide transactions for now
            binding.tvNoTransactions.visibility = View.VISIBLE
            binding.rvTransactions.visibility = View.GONE
            
            Log.d("SimpleLoyaltyActivity", "UI updated successfully")
            
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Error updating UI: ${e.message}")
        }
    }
    
    private fun saveData() {
        try {
            val prefs = getSharedPreferences("LoyaltyPrefs", MODE_PRIVATE)
            prefs.edit().apply {
                putInt("email_count", emailCount)
                putInt("total_points", totalPoints)
                apply()
            }
            Log.d("SimpleLoyaltyActivity", "Data saved successfully")
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Error saving data: ${e.message}")
        }
    }
    
    private fun getCurrentUserEmail(): String? {
        return try {
            val prefs = getSharedPreferences("SupabasePrefs", MODE_PRIVATE)
            prefs.getString("userEmail", null)
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Error getting user email: ${e.message}")
            null
        }
    }
    
    private fun makeFullScreen() {
        try {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).let {
                it.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            window.statusBarColor = android.graphics.Color.TRANSPARENT
        } catch (e: Exception) {
            Log.e("SimpleLoyaltyActivity", "Error making fullscreen: ${e.message}")
        }
    }
}

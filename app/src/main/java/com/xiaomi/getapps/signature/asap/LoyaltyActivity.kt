package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.xiaomi.getapps.signature.asap.databinding.ActivityLoyaltyBinding
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class LoyaltyActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLoyaltyBinding
    private val emailSentReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            loadUser()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        makeFullScreen()

        binding = ActivityLoyaltyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        SupabaseLoyaltyManager.init(this)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefresh.setOnClickListener { loadUser() }

        binding.btnTestEmail.setOnClickListener {
            lifecycleScope.launch {
                Log.d("LoyaltyActivity", "Processing email action...")

                val result = SupabaseLoyaltyManager.getInstance().processEmailAction()

                if (result.isSuccess) {
                    Log.d("LoyaltyActivity", "Email action processed successfully!")
                    loadUser()
                } else {
                    Log.e("LoyaltyActivity",
                        "Email action failed: ${result.exceptionOrNull()?.message}"
                    )
                }
            }
        }

        loadUser()
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(
            emailSentReceiver,
            android.content.IntentFilter("com.xiaomi.getapps.signature.asap.EMAIL_SENT"),
            android.content.Context.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(emailSentReceiver)
        } catch (_: Exception) {}
    }

    /**
     * Load user + loyalty stats from Supabase
     */
    private fun loadUser() {
        lifecycleScope.launch {
            try {
                val email = SupabaseManager.getCurrentUserEmail()

                if (email.isNullOrEmpty()) {
                    Log.e("LoyaltyActivity", "User not signed in")
                    binding.tvUserName.text = "Not signed in"
                    binding.tvUserEmail.text = "Please sign in first"
                    resetStatsUI()
                    return@launch
                }

                Log.d("LoyaltyActivity", "Loading data for: $email")

                // Fetch user profile (name + email)
                val profile = SupabaseManager.fetchAuthUser()

                val name = profile.getOrNull()?.first ?: email.substringBefore("@")

                binding.tvUserName.text = "Name: $name"
                binding.tvUserEmail.text = "Email: $email"

                // Fetch loyalty stats
                val statsResult = SupabaseLoyaltyManager.getInstance().getLoyaltyData()

                if (statsResult.isSuccess) {
                    val stats = statsResult.getOrNull()!!

                    Log.d("LoyaltyActivity", "Loaded loyalty stats: $stats")

                    binding.tvTotalPoints.text = stats.totalPoints.toString()
                    binding.tvEmailCount.text = "Emails Sent: ${stats.emailCount}"
                    binding.tvEmailPoints.text = "Points from Emails: ${stats.emailPoints}"

                    binding.progressBar.max = stats.emailThreshold
                    val remainder = stats.emailCount % stats.emailThreshold
                    val untilNext =
                        if (remainder == 0) stats.emailThreshold else stats.emailThreshold - remainder

                    binding.progressBar.progress = remainder
                    binding.tvProgressText.text = "$untilNext emails to next point"

                    if (stats.transactions.isEmpty()) {
                        binding.tvNoTransactions.visibility = View.VISIBLE
                    } else {
                        binding.tvNoTransactions.visibility = View.GONE
                    }

                } else {
                    Log.e(
                        "LoyaltyActivity",
                        "Failed to get loyalty stats: ${statsResult.exceptionOrNull()?.message}"
                    )
                    resetStatsUI()
                }

            } catch (e: Exception) {
                Log.e("LoyaltyActivity", "Error loading user data: ${e.message}", e)
                resetStatsUI()
            }
        }
    }

    /**
     * Reset UI when no data or error
     */
    private fun resetStatsUI() {
        binding.tvTotalPoints.text = "0"
        binding.tvEmailCount.text = "Emails Sent: 0"
        binding.tvEmailPoints.text = "Points from Emails: 0"
        binding.progressBar.progress = 0
        binding.progressBar.max = 10
        binding.tvProgressText.text = "0 emails to next point"
        binding.tvNoTransactions.visibility = View.VISIBLE
    }

    /**
     * Full-screen immersive UI
     */
    private fun makeFullScreen() {
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        WindowInsetsControllerCompat(window, window.decorView).let {
            it.hide(
                WindowInsetsCompat.Type.statusBars() or
                        WindowInsetsCompat.Type.navigationBars()
            )
            it.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
    }
}

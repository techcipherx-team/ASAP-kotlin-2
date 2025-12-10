package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.xiaomi.getapps.signature.asap.databinding.ActivityLoyaltyBinding
import kotlinx.coroutines.launch

/**
 * Hybrid Loyalty Activity - Uses Supabase when available, falls back to local storage
 */
class HybridLoyaltyActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLoyaltyBinding
    private val hybridLoyaltyManager = HybridLoyaltyManager.getInstance()
    private val emailSentReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            loadLoyaltyData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            HybridLoyaltyManager.init(this)
        } catch (e: Exception) {
            Log.e("HybridLoyaltyActivity", "Failed init: ${e.message}")
        }

        makeFullScreen()
        binding = ActivityLoyaltyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupClickListeners()
        loadLoyaltyData()
    }

    private fun setupClickListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnRefresh.setOnClickListener {
            loadLoyaltyData()
            Toast.makeText(this, "Refreshing...", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestEmail.setOnClickListener {
            simulateEmailAction()
        }
    }

    private fun loadLoyaltyData() {
        lifecycleScope.launch {
            try {
        binding.progressBar.visibility = View.VISIBLE

                val result = hybridLoyaltyManager.getLoyaltyData()
                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) updateUI(data)

                } else {
                    showError("Failed to load loyalty data")
                }
            } catch (e: Exception) {
                showError("Error: ${e.message}")
            } finally {
                binding.progressBar.visibility = View.GONE
            }
        }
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

    private fun simulateEmailAction() {
        lifecycleScope.launch {
            binding.btnTestEmail.isEnabled = false
            binding.btnTestEmail.text = "Processing..."

            try {
                val result = hybridLoyaltyManager.processEmailAction()

                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) updateUI(data)
                    Toast.makeText(this@HybridLoyaltyActivity, "Email sent!", Toast.LENGTH_SHORT)
                        .show()
                } else {
                    showError("Failed to process email")
                }

            } catch (e: Exception) {
                showError("Error: ${e.message}")

            } finally {
                binding.btnTestEmail.isEnabled = true
                binding.btnTestEmail.text = "Simulate Sending Email"
            }
        }
    }

    private fun updateUI(data: HybridLoyaltyManager.LoyaltyData) {
        try {
            binding.tvUserName.text = "User"
            binding.tvUserEmail.text = getCurrentUserEmail() ?: "user@example.com"

            binding.tvTotalPoints.text = data.totalPoints.toString()

            // NEW FIX — tvUserLevel EXISTS NOW
            val level = when {
                data.totalPoints >= 100 -> "Platinum"
                data.totalPoints >= 50 -> "Gold"
                data.totalPoints >= 20 -> "Silver"
                else -> "Bronze"
            }
            binding.tvUserLevel.text = level

            binding.tvEmailCount.text = data.emailCount.toString()
            binding.tvEmailPoints.text = "Points from Emails: ${data.emailPoints}"

            // PROGRESS BAR
            val remainder = data.emailCount % data.emailThreshold
            val progress = if (remainder == 0) data.emailThreshold else remainder

            binding.progressBar.max = data.emailThreshold
            binding.progressBar.progress = progress

            try {
                binding.emailRingProgress.setColors(0xFFFF007A.toInt(), 0xFFEEEEEE.toInt())
                binding.emailRingProgress.setStrokeWidthDp(10f)
                binding.emailRingProgress.setMax(data.emailThreshold)
                val start = binding.emailRingProgress.getProgress()
                val end = progress
                val animator = android.animation.ValueAnimator.ofInt(start, end)
                animator.duration = 400
                animator.addUpdateListener { v ->
                    val p = v.animatedValue as Int
                    binding.emailRingProgress.setProgress(p)
                }
                animator.start()
            } catch (_: Exception) {}

            try {
                val partnersMax = 10
                val partnersProgress = data.emailCount % partnersMax
                val target = if (partnersProgress == 0) partnersMax else partnersProgress
                binding.partnersProgress.max = partnersMax
                binding.partnersProgress.progress = target
                binding.partnersRingProgress.setColors(0xFF00C853.toInt(), 0xFFEEEEEE.toInt())
                binding.partnersRingProgress.setStrokeWidthDp(10f)
                binding.partnersRingProgress.setMax(partnersMax)
                val start2 = binding.partnersRingProgress.getProgress()
                val animator2 = android.animation.ValueAnimator.ofInt(start2, target)
                animator2.duration = 400
                animator2.addUpdateListener { v ->
                    val p = v.animatedValue as Int
                    binding.partnersRingProgress.setProgress(p)
                }
                animator2.start()
            } catch (_: Exception) {}

            // Active Features progress wiring
            run {
                val emailMax = 30
                val emailUsed = kotlin.math.min(data.emailCount, emailMax)
                binding.emailFeatureProgressBar.max = emailMax
                binding.emailFeatureProgressBar.progress = emailUsed
                binding.tvEmailFeatureRatio.text = "$emailUsed/$emailMax"
                binding.tvEmailFeatureCreditsLeft.text = "${emailUsed} credits left"
            }

            run {
                val prefs = getSharedPreferences("HybridLoyaltyPrefs", MODE_PRIVATE)
                val analyticsMax = 30
                val analyticsUsed = prefs.getInt("feature_analytics_used", 25).coerceIn(0, analyticsMax)
                binding.analyticsProgressBar.max = analyticsMax
                binding.analyticsProgressBar.progress = analyticsUsed
                binding.tvAnalyticsRatio.text = "$analyticsUsed/$analyticsMax"
                binding.tvAnalyticsCreditsLeft.text = "${analyticsUsed} credits left"
            }

            run {
                val prefs = getSharedPreferences("HybridLoyaltyPrefs", MODE_PRIVATE)
                val priorityMax = 20
                val priorityUsed = prefs.getInt("feature_priority_used", 2).coerceIn(0, priorityMax)
                binding.priorityProgressBar.max = priorityMax
                binding.priorityProgressBar.progress = priorityUsed
                binding.tvPriorityRatio.text = "$priorityUsed/$priorityMax"
                binding.tvPriorityCreditsLeft.text = "${priorityUsed} credits left"
            }

            binding.tvProgressText.text =
                "${data.emailsUntilNextPoint} emails to next point"

            if (data.transactions.isEmpty()) {
                binding.tvNoTransactions.visibility = View.VISIBLE
                binding.rvTransactions.visibility = View.GONE
            } else {
                binding.tvNoTransactions.visibility = View.GONE
                binding.rvTransactions.visibility = View.VISIBLE
                if (binding.rvTransactions.layoutManager == null) {
                    binding.rvTransactions.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
                }
                val recent = if (data.transactions.size > 3) data.transactions.take(3) else data.transactions
                binding.rvTransactions.adapter = HybridTransactionAdapter(recent)

                binding.tvViewAll.setOnClickListener {
                    startActivity(android.content.Intent(this, TransactionsActivity::class.java))
                }
            }

        } catch (e: Exception) {
            Log.e("HybridLoyaltyActivity", "UI error: ${e.message}")
        }
    }

    private fun showError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

        binding.tvUserName.text = "Error"
        binding.tvUserEmail.text = message
        binding.tvTotalPoints.text = "0"
        binding.tvEmailCount.text = "0"
        binding.tvEmailPoints.text = "Points from Emails: 0"
        binding.tvUserLevel.text = "Bronze"
    }

    private fun getCurrentUserEmail(): String? {
        return getSharedPreferences("supabase_auth", MODE_PRIVATE)
            .getString("user_email", null)
    }

    private fun makeFullScreen() {
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

class HybridTransactionAdapter(
    private val transactions: List<HybridLoyaltyManager.Transaction>
) : androidx.recyclerview.widget.RecyclerView.Adapter<HybridTransactionAdapter.ViewHolder>() {
    class ViewHolder(view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view) {
        val tvReason: android.widget.TextView = view.findViewById(R.id.tvTransactionReason)
        val tvDate: android.widget.TextView = view.findViewById(R.id.tvTransactionDate)
        val tvPoints: android.widget.TextView = view.findViewById(R.id.tvTransactionPoints)
    }
    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ViewHolder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(R.layout.item_transaction, parent, false)
        return ViewHolder(view)
    }
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val t = transactions[position]
        holder.tvReason.text = t.reason ?: "Earned points for ${t.action}"
        holder.tvDate.text = t.createdAt
        val pts = if (t.type == "earned") "+${t.points}" else "-${t.points}"
        holder.tvPoints.text = pts
        holder.tvPoints.setTextColor(if (t.type == "earned") 0xFF4CAF50.toInt() else 0xFFF44336.toInt())
    }
    override fun getItemCount(): Int = transactions.size
}

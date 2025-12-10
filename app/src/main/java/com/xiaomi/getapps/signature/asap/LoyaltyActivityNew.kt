package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.xiaomi.getapps.signature.asap.databinding.ActivityLoyaltyBinding
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject

class LoyaltyActivityNew : AppCompatActivity() {

    private lateinit var binding: ActivityLoyaltyBinding
    private lateinit var transactionAdapter: LoyaltyTransactionAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SmartLoyaltyManager.init(applicationContext)

        binding = ActivityLoyaltyBinding.inflate(layoutInflater)
        setContentView(binding.root)
        makeFullScreen()

        setupRecycler()
        binding.btnBack.setOnClickListener { finish() }

        binding.btnRefresh.setOnClickListener {
            loadAll()
        }

        binding.btnTestEmail.setOnClickListener {
            lifecycleScope.launch {
                binding.btnTestEmail.isEnabled = false
                try {
                    val result = SmartLoyaltyManager.getInstance().processEmailAction()
                    if (result.isSuccess) {
                        val json = result.getOrNull()!!
                        Log.d("LoyaltyActivityNew", "RPC result: $json")
                        // refresh UI
                        loadAll()
                    } else {
                        Log.e("LoyaltyActivityNew", "Email action failed: ${result.exceptionOrNull()?.message}")
                    }
                } finally {
                    binding.btnTestEmail.isEnabled = true
                }
            }
        }

        loadAll()
    }

    private fun setupRecycler() {
        transactionAdapter = LoyaltyTransactionAdapter(emptyList())
        binding.rvTransactions.layoutManager = LinearLayoutManager(this)
        binding.rvTransactions.adapter = transactionAdapter
    }

    private fun loadAll() {
        lifecycleScope.launch {
            try {
                val dataResult = SmartLoyaltyManager.getInstance().getLoyaltyData()
                if (dataResult.isSuccess) {
                    val data = dataResult.getOrNull()!!
                    binding.tvTotalPoints.text = data.totalPoints.toString()
                    binding.tvEmailCount.text = "Emails Sent: ${data.emailCount}"
                    binding.tvEmailPoints.text = "Points from Emails: ${data.emailPoints}"
                    binding.progressBar.max = data.emailThreshold
                    val remainder = data.emailCount % data.emailThreshold
                    binding.progressBar.progress = remainder
                    binding.tvProgressText.text = "${data.emailsUntilNextPoint} emails to next point"

                    transactionAdapter.updateTransactions(data.transactions)
                    binding.tvNoTransactions.visibility = if (data.transactions.isEmpty()) View.VISIBLE else View.GONE
                } else {
                    Log.e("LoyaltyActivityNew", "Failed to load data: ${dataResult.exceptionOrNull()?.message}")
                    showErrorState()
                }
            } catch (e: Exception) {
                Log.e("LoyaltyActivityNew", "loadAll error: ${e.message}", e)
                showErrorState()
            }
        }
    }

    private fun showErrorState() {
        binding.tvUserName.text = "Guest"
        binding.tvUserEmail.text = ""
        binding.tvTotalPoints.text = "0"
        binding.tvEmailCount.text = "Emails Sent: 0"
        binding.tvEmailPoints.text = "Points from Emails: 0"
        binding.progressBar.progress = 0
        binding.tvProgressText.text = "Sign in to start earning"
        binding.tvNoTransactions.visibility = View.VISIBLE
    }

    private fun makeFullScreen() {
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
    }
}

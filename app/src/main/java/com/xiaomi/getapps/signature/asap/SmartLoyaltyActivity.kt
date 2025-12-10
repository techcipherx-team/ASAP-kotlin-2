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
 * Smart Loyalty Activity - Simplified and efficient
 * Uses SmartLoyaltyManager for direct database integration
 */
class SmartLoyaltyActivity : AppCompatActivity() {
    
    private lateinit var binding: ActivityLoyaltyBinding
    private val smartLoyaltyManager = SmartLoyaltyManager.getInstance()
    private val emailSentReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            loadLoyaltyData()
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        makeFullScreen()
        binding = ActivityLoyaltyBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        setupClickListeners()
        loadLoyaltyData()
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
                // Skip database test for now to see actual errors
                Log.d("SmartLoyaltyActivity", "Skipping database test to debug actual issue")
                
                binding.progressBar?.visibility = View.VISIBLE
                
                val result = smartLoyaltyManager.getLoyaltyData()
                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) {
                        updateUI(data)
                    }
                } else {
                    val error = result.exceptionOrNull()?.message
                    Log.e("SmartLoyaltyActivity", "Failed to load loyalty data: $error")
                    showError("Failed to load loyalty data: $error")
                }
            } catch (e: Exception) {
                Log.e("SmartLoyaltyActivity", "Error in loadLoyaltyData: ${e.message}", e)
                showError("Error: ${e.message}")
            } finally {
                binding.progressBar?.visibility = View.GONE
            }
        }
    }
    
    private fun simulateEmailAction() {
        lifecycleScope.launch {
            try {
                binding.btnTestEmail.isEnabled = false
                binding.btnTestEmail.text = "Processing..."
                
                Log.d("SmartLoyaltyActivity", "=== Starting email action ===")
                val result = smartLoyaltyManager.processEmailAction()
                
                Log.d("SmartLoyaltyActivity", "Email action result success: ${result.isSuccess}")
                
                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) {
                        Log.d("SmartLoyaltyActivity", "Loyalty data: $data")
                        updateUI(data)
                        Toast.makeText(this@SmartLoyaltyActivity, "Email sent! Points updated.", Toast.LENGTH_LONG).show()
                    } else {
                        Log.e("SmartLoyaltyActivity", "Loyalty data is null")
                        Toast.makeText(this@SmartLoyaltyActivity, "Failed: No data returned", Toast.LENGTH_LONG).show()
                    }
                } else {
                    val error = result.exceptionOrNull()
                    Log.e("SmartLoyaltyActivity", "Email action failed: ${error?.message}")
                    error?.printStackTrace()
                    Toast.makeText(this@SmartLoyaltyActivity, "Error: ${error?.message}", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Log.e("SmartLoyaltyActivity", "Exception: ${e.message}", e)
                e.printStackTrace()
                Toast.makeText(this@SmartLoyaltyActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                binding.btnTestEmail.isEnabled = true
                binding.btnTestEmail.text = "Simulate Sending Email"
            }
        }
    }
    
    private fun updateUI(data: SmartLoyaltyManager.LoyaltyData) {
        // Update user info
        binding.tvUserName.text = "User"
        binding.tvUserEmail.text = getCurrentUserEmail() ?: "user@example.com"
        
        // Update total points
        binding.tvTotalPoints.text = data.totalPoints.toString()
        
        // Update user level based on points
        val level = when {
            data.totalPoints >= 100 -> "Platinum"
            data.totalPoints >= 50 -> "Gold"
            data.totalPoints >= 20 -> "Silver"
            else -> "Bronze"
        }
        binding.tvUserLevel.text = level
        
        // Update email progress
        binding.tvEmailCount.text = "Emails Sent: ${data.emailCount}"
        binding.tvEmailPoints.text = "Points from Emails: ${data.emailPoints}"
        
       
        // Update progress bar
        val remainder = data.emailCount % data.emailThreshold
        val progress = if (remainder == 0) data.emailThreshold else remainder
        binding.progressBar?.max = data.emailThreshold
        binding.progressBar?.progress = progress
        
        val untilNext = if (remainder == 0) data.emailThreshold else data.emailThreshold - remainder
        binding.tvProgressText.text = "$untilNext emails to next point"
        
        // Update transactions
        updateTransactions(data.transactions)
    }
    
    private fun updateTransactions(transactions: List<SmartLoyaltyManager.LoyaltyTransaction>) {
        if (transactions.isEmpty()) {
            binding.tvNoTransactions.visibility = View.VISIBLE
            binding.rvTransactions.visibility = View.GONE
        } else {
            binding.tvNoTransactions.visibility = View.GONE
            binding.rvTransactions.visibility = View.VISIBLE
            
            // Simple adapter for transactions
            val adapter = SimpleTransactionAdapter(transactions)
            binding.rvTransactions.adapter = adapter
        }
    }
    
    private fun showError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        binding.tvUserName.text = "Error"
        binding.tvUserEmail.text = message
        binding.tvTotalPoints.text = "0"
        binding.tvEmailCount.text = "Emails Sent: 0"
        binding.tvEmailPoints.text = "Points from Emails: 0"
    }
    
    private fun getCurrentUserEmail(): String? {
        return try {
            val prefs = getSharedPreferences("supabase_auth", MODE_PRIVATE)
            prefs.getString("user_email", null)
        } catch (e: Exception) {
            null
        }
    }
    
    private fun makeFullScreen() {
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let {
            it.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
    }
}

/**
 * Simple transaction adapter
 */
class SimpleTransactionAdapter(
    private val transactions: List<SmartLoyaltyManager.LoyaltyTransaction>
) : androidx.recyclerview.widget.RecyclerView.Adapter<SimpleTransactionAdapter.ViewHolder>() {
    
    class ViewHolder(view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view) {
        val tvReason: TextView = view.findViewById(R.id.tvTransactionReason)
        val tvDate: TextView = view.findViewById(R.id.tvTransactionDate)
        val tvPoints: TextView = view.findViewById(R.id.tvTransactionPoints)
    }
    
    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ViewHolder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(R.layout.item_transaction, parent, false)
        return ViewHolder(view)
    }
    
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val transaction = transactions[position]
        
        holder.tvReason.text = transaction.reason ?: "Earned points for ${transaction.actionId}"
        
        // Format date
        try {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.getDefault())
            sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
            val date = sdf.parse(transaction.createdAt)
            val now = java.util.Date()
            val diff = now.time - (date?.time ?: 0)
            
            val timeAgo = when {
                diff < 60000 -> "Just now"
                diff < 3600000 -> "${diff / 60000} min ago"
                diff < 86400000 -> "${diff / 3600000} hours ago"
                else -> "${diff / 86400000} days ago"
            }
            holder.tvDate.text = timeAgo
        } catch (e: Exception) {
            holder.tvDate.text = "Unknown time"
        }
        
        // Set points with sign and color
        val pointsText = if (transaction.txType == "credit") "+${transaction.points}" else "-${transaction.points}"
        holder.tvPoints.text = pointsText
        holder.tvPoints.setTextColor(
            if (transaction.txType == "credit") 0xFF4CAF50.toInt() else 0xFFF44336.toInt()
        )
    }
    
    override fun getItemCount(): Int = transactions.size
}

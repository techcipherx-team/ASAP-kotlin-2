package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class TestLoyaltyActivity : AppCompatActivity() {
    private lateinit var tvStatus: TextView
    private lateinit var btnSendEmail: Button
    private lateinit var btnCheckStats: Button
    private var emailCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Create simple layout programmatically
        val layout = androidx.appcompat.widget.LinearLayoutCompat(this).apply {
            orientation = androidx.appcompat.widget.LinearLayoutCompat.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        
        tvStatus = TextView(this).apply {
            text = "Test Loyalty System\n\nClick buttons to test functionality"
            textSize = 16f
            setPadding(0, 0, 0, 24)
        }
        
        btnSendEmail = Button(this).apply {
            text = "Simulate Sending Email"
            setOnClickListener { sendEmail() }
        }
        
        btnCheckStats = Button(this).apply {
            text = "Check Loyalty Stats"
            setOnClickListener { checkStats() }
        }
        
        layout.addView(tvStatus)
        layout.addView(btnSendEmail)
        layout.addView(btnCheckStats)
        
        setContentView(layout)
    }

    private fun sendEmail() {
        lifecycleScope.launch {
            try {
                if (!SupabaseManager.isUserSignedIn()) {
                    Toast.makeText(this@TestLoyaltyActivity, "Please sign in first", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                
                emailCount++
                val actionData = """
                {
                    "recipient": "test@example.com",
                    "subject": "Test Email #$emailCount",
                    "brand_name": "Test Brand"
                }
                """.trimIndent()
                
                val result = SupabaseManager.trackAction("email_sent", actionData)
                if (result.isSuccess) {
                    tvStatus.text = "Email #$emailCount sent successfully!\n\nCheck loyalty stats to see points earned."
                    Toast.makeText(this@TestLoyaltyActivity, "Email sent!", Toast.LENGTH_SHORT).show()
                } else {
                    val error = result.exceptionOrNull()?.message
                    tvStatus.text = "Failed to send email: $error"
                    Toast.makeText(this@TestLoyaltyActivity, "Failed: $error", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                tvStatus.text = "Error: ${e.message}"
                Toast.makeText(this@TestLoyaltyActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun checkStats() {
        lifecycleScope.launch {
            try {
                if (!SupabaseManager.isUserSignedIn()) {
                    Toast.makeText(this@TestLoyaltyActivity, "Please sign in first", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                
                val email = SupabaseManager.getCurrentUserEmail() ?: ""
                val stats = SupabaseManager.getUserLoyaltyStats(email)
                
                val transactionsResult = SupabaseManager.getLoyaltyTransactions(email, 5)
                val transactions = transactionsResult.getOrNull()?.take(3) ?: emptyList()
                
                val transactionsText = transactions.joinToString("\n") { 
                    "${it.reason} (${it.pointsUsed} points)" 
                }
                
                tvStatus.text = """
                === LOYALTY STATS ===
                Total Points: ${stats.totalPoints}
                Email Points: ${stats.emailPoints}
                Emails Sent: ${stats.emailCount}
                Email Threshold: ${stats.emailThreshold}
                Emails Until Next Point: ${stats.emailsUntilNextPoint}
                
                === RECENT TRANSACTIONS ===
                ${if (transactions.isNotEmpty()) transactionsText else "No transactions yet"}
                """.trimIndent()
                
            } catch (e: Exception) {
                tvStatus.text = "Error checking stats: ${e.message}"
                Toast.makeText(this@TestLoyaltyActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}

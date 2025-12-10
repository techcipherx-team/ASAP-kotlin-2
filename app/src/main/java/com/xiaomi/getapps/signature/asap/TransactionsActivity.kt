package com.xiaomi.getapps.signature.asap

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.xiaomi.getapps.signature.asap.databinding.ActivityTransactionsBinding
import kotlinx.coroutines.launch

class TransactionsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTransactionsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTransactionsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }

        binding.rvAllTransactions.layoutManager = LinearLayoutManager(this)

        lifecycleScope.launch {
            val result = HybridLoyaltyManager.getInstance().getLoyaltyData()
            val data = result.getOrNull()
            val list = data?.transactions ?: emptyList()
            binding.rvAllTransactions.adapter = HybridTransactionAdapter(list)
        }
    }
}

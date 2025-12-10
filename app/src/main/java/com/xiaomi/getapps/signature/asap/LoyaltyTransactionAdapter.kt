package com.xiaomi.getapps.signature.asap

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class LoyaltyTransactionAdapter(
    private var transactions: List<SmartLoyaltyManager.LoyaltyTransaction>
) : RecyclerView.Adapter<LoyaltyTransactionAdapter.Holder>() {

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val tvAction: TextView = view.findViewById(android.R.id.text1)
        val tvDetail: TextView = view.findViewById(android.R.id.text2)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context)
            .inflate(android.R.layout.simple_list_item_2, parent, false)
        return Holder(v)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val t = transactions[position]
        val actionLabel = when (t.actionId) {
            1 -> "Email Sent"
            else -> "Action"
        }
        val typeLabel = t.txType.replaceFirstChar { it.uppercase() }
        holder.tvAction.text = "$typeLabel • $actionLabel • ${t.points} pts"
        
        val details = StringBuilder()
        if (!t.reason.isNullOrBlank()) {
            details.append(t.reason)
        }
        if (details.isNotEmpty()) {
            details.append(" • ")
        }
        
        // Format date nicely
        val formattedTime = try {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.getDefault())
            sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
            val date = sdf.parse(t.createdAt)
            val now = java.util.Date()
            val diff = now.time - (date?.time ?: 0)
            
            when {
                diff < 60000 -> "Just now"
                diff < 3600000 -> "${diff / 60000} min ago"
                diff < 86400000 -> "${diff / 3600000} hours ago"
                else -> "${diff / 86400000} days ago"
            }
        } catch (e: Exception) {
            t.createdAt
        }
        
        details.append(formattedTime)
        holder.tvDetail.text = details.toString()
    }

    override fun getItemCount(): Int = transactions.size

    fun updateTransactions(list: List<SmartLoyaltyManager.LoyaltyTransaction>) {
        transactions = list
        notifyDataSetChanged()
    }
}

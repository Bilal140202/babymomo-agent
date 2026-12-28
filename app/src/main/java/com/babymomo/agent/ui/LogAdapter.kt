package com.babymomo.agent.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.babymomo.agent.R
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.databinding.ItemLogBinding

class LogAdapter : RecyclerView.Adapter<LogAdapter.LogViewHolder>() {

    private val items = mutableListOf<AgentLog>()

    fun addLog(log: AgentLog) {
        items.add(log)
        if (items.size > 300) {
            items.removeAt(0)
            notifyItemRemoved(0)
        }
        notifyItemInserted(items.size - 1)
    }

    fun setLogs(logs: List<AgentLog>) {
        items.clear()
        items.addAll(logs)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LogViewHolder {
        val binding = ItemLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return LogViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LogViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class LogViewHolder(private val binding: ItemLogBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(log: AgentLog) {
            val ctx = binding.root.context
            binding.tvTime.text = log.formattedTime()
            binding.tvMessage.text = log.message
            val (label, colorRes) = when (log.type) {
                AgentLog.LogType.INFO -> "[INFO]" to R.color.secondary
                AgentLog.LogType.ACTION -> "[ACT]" to R.color.primary
                AgentLog.LogType.SUCCESS -> "[OK]" to R.color.success
                AgentLog.LogType.WARNING -> "[WARN]" to R.color.warning
                AgentLog.LogType.ERROR -> "[ERR]" to R.color.error
                AgentLog.LogType.THINKING -> "[AI]" to R.color.primary
            }
            binding.tvType.text = label
            binding.tvType.setTextColor(ContextCompat.getColor(ctx, colorRes))
        }
    }
}

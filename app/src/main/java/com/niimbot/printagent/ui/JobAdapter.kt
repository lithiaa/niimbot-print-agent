package com.niimbot.printagent.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.niimbot.printagent.R
import com.niimbot.printagent.data.PrintJob
import com.niimbot.printagent.data.PrintQueueRules
import com.niimbot.printagent.data.PrintStatus
import com.niimbot.printagent.label.BuyerNoticeLabelGenerator
import com.niimbot.printagent.label.ShippingLabelPdf
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale

class JobAdapter(
    private val onCancel: (PrintJob) -> Unit,
    private val onRetry: (PrintJob) -> Unit
) : RecyclerView.Adapter<JobAdapter.JobViewHolder>() {
    private var jobs: List<PrintJob> = emptyList()

    fun submitList(newJobs: List<PrintJob>) {
        jobs = newJobs
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): JobViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_print_job, parent, false)
        return JobViewHolder(view)
    }

    override fun onBindViewHolder(holder: JobViewHolder, position: Int) = holder.bind(jobs[position])

    override fun getItemCount(): Int = jobs.size

    inner class JobViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView = view.findViewById(R.id.tv_job_nama)
        private val sku: TextView = view.findViewById(R.id.tv_job_sku)
        private val price: TextView = view.findViewById(R.id.tv_job_harga)
        private val qty: TextView = view.findViewById(R.id.tv_job_qty)
        private val status: TextView = view.findViewById(R.id.tv_job_status)
        private val time: TextView = view.findViewById(R.id.tv_job_time)
        private val retry: TextView = view.findViewById(R.id.tv_job_retry)
        private val cancel: MaterialButton = view.findViewById(R.id.btn_cancel_job)
        private val retryButton: MaterialButton = view.findViewById(R.id.btn_retry_job)
        private val icon: ImageView = view.findViewById(R.id.iv_job_icon)

        fun bind(job: PrintJob) {
            val context = itemView.context
            val isBuyerNotice = job.labelLayout == BuyerNoticeLabelGenerator.LAYOUT_NAME
            val isPdf = job.labelLayout == ShippingLabelPdf.JOB_LAYOUT
            name.text = job.nama
            icon.setImageResource(if (isPdf) R.drawable.ic_local_shipping else R.drawable.ic_printer)
            sku.text = when {
                isPdf -> context.getString(R.string.pdf_receipt_job_type, ShippingLabelPdf.parsePaperSize(job.labelSize).compactLabel)
                isBuyerNotice -> context.getString(R.string.buyer_notice_queue_size)
                else -> context.getString(R.string.product_sku_value, job.sku)
            }
            price.text = when {
                isPdf && job.pageCount > 0 -> context.getString(
                    R.string.pdf_receipt_job_pages,
                    job.pageCount,
                    job.qty,
                    ShippingLabelPdf.totalLabels(job.pageCount, job.qty)
                )
                isPdf -> context.getString(R.string.pdf_receipt_job_copies, job.qty)
                isBuyerNotice -> context.getString(R.string.buyer_notice_queue_description)
                else -> "Rp ${NumberFormat.getNumberInstance(Locale.GERMANY).format(job.hargaJual)}"
            }
            qty.text = context.getString(R.string.job_quantity, job.qty)
            when (job.status) {
                PrintStatus.PENDING -> setStatus(context.getString(R.string.job_status_pending), "#F59E0B")
                PrintStatus.PRINTING -> setStatus(context.getString(R.string.job_status_printing), "#3B82F6")
                PrintStatus.DONE -> setStatus(context.getString(R.string.job_status_done), "#10B981")
                PrintStatus.FAILED -> setStatus(context.getString(R.string.job_status_failed), "#EF4444")
                PrintStatus.CANCELLED -> setStatus(context.getString(R.string.job_status_cancelled), "#6B7280")
            }
            time.text = SimpleDateFormat("HH:mm:ss dd/MM", Locale.getDefault()).format(job.createdAt)
            retry.visibility = if (job.retryCount > 0 || job.errorMessage != null) View.VISIBLE else View.GONE
            retry.text = buildString {
                if (job.retryCount > 0) append(context.getString(R.string.job_retry_count, job.retryCount))
                job.errorMessage?.let {
                    if (isNotEmpty()) append(" - ")
                    append(localizeLegacyPrintMessage(it))
                }
            }
            cancel.visibility = if (PrintQueueRules.canCancel(job.status)) View.VISIBLE else View.GONE
            cancel.setOnClickListener { onCancel(job) }
            TooltipCompat.setTooltipText(cancel, context.getString(R.string.job_cancel_action))
            retryButton.visibility = if (PrintQueueRules.canRetry(job.status)) View.VISIBLE else View.GONE
            retryButton.setOnClickListener { onRetry(job) }
            TooltipCompat.setTooltipText(retryButton, context.getString(R.string.job_retry_action))
        }

        private fun setStatus(label: String, color: String) {
            status.text = label
            status.setTextColor(Color.parseColor(color))
        }
    }
}

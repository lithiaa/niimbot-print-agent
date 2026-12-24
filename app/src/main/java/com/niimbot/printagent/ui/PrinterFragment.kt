package com.niimbot.printagent.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.niimbot.printagent.R
import com.niimbot.printagent.ble.XPrinterBluetoothManager
import com.niimbot.printagent.data.AppDatabase
import com.niimbot.printagent.data.LogAction
import com.niimbot.printagent.data.PrintJob
import com.niimbot.printagent.data.PrintLog
import com.niimbot.printagent.data.PrintStatus
import com.niimbot.printagent.data.PrinterConfig
import com.niimbot.printagent.data.pruneHistory
import com.niimbot.printagent.label.ShippingLabelPdf
import com.niimbot.printagent.service.PrintForegroundService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

@AndroidEntryPoint
class PrinterFragment : Fragment() {
    @Inject lateinit var database: AppDatabase
    @Inject lateinit var xPrinterManager: XPrinterBluetoothManager

    private var tvPrinterName: TextView? = null
    private var tvPrinterMac: TextView? = null
    private var tvPrinterModel: TextView? = null
    private var tvConnectionStatus: TextView? = null
    private var tvBattery: TextView? = null
    private var btnScan: Button? = null
    private var btnTestPrint: Button? = null
    private var progressBar: ProgressBar? = null
    private var rvDevices: RecyclerView? = null
    private var tvDiscoveredLabel: TextView? = null
    private var deviceAdapter: DeviceAdapter? = null
    private var btnForgetPrinter: Button? = null
    private var btnReconnectPrinter: Button? = null
    private var savedPrinter: PrinterConfig? = null
    private var rvPrintQueue: RecyclerView? = null
    private var tvPrintQueueEmpty: TextView? = null
    private var printQueueAdapter: JobAdapter? = null
    private lateinit var printerTypeDropdown: AutoCompleteTextView
    private var selectedChoice = PrinterChoice.XPRINTER_203

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_printer, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        setupPrinterTypeDropdown()
        setupDeviceList()
        observePrinterConfig()
        observeConnectionState()
        setupClickListeners()
        observePrintQueue()
    }

    private fun bindViews(view: View) {
        tvPrinterName = view.findViewById(R.id.tv_printer_name)
        tvPrinterMac = view.findViewById(R.id.tv_printer_mac)
        tvPrinterModel = view.findViewById(R.id.tv_printer_model)
        tvConnectionStatus = view.findViewById(R.id.tv_connection_status)
        tvBattery = view.findViewById(R.id.tv_battery)
        btnScan = view.findViewById(R.id.btn_scan)
        btnTestPrint = view.findViewById(R.id.btn_test_print)
        progressBar = view.findViewById(R.id.progress_scan)
        rvDevices = view.findViewById(R.id.rv_devices)
        tvDiscoveredLabel = view.findViewById(R.id.tv_discovered_label)
        btnForgetPrinter = view.findViewById(R.id.btn_forget_printer)
        btnReconnectPrinter = view.findViewById(R.id.btn_reconnect_printer)
        rvPrintQueue = view.findViewById(R.id.rv_printer_queue)
        tvPrintQueueEmpty = view.findViewById(R.id.tv_printer_queue_empty)
        printerTypeDropdown = view.findViewById(R.id.dropdown_printer_type)
    }

    private fun setupPrinterTypeDropdown() {
        printerTypeDropdown.setAdapter(
            ArrayAdapter(requireContext(), R.layout.item_label_dropdown, PrinterChoice.entries.map { it.label })
        )
        printerTypeDropdown.setText(selectedChoice.label, false)
        btnScan?.setText(R.string.load_paired_xprinters)
        printerTypeDropdown.setOnClickListener { printerTypeDropdown.showDropDown() }
        printerTypeDropdown.setOnItemClickListener { parent, _, position, _ ->
            val label = parent.getItemAtPosition(position)?.toString()
            selectedChoice = PrinterChoice.entries.firstOrNull { it.label == label } ?: PrinterChoice.XPRINTER_203
            deviceAdapter?.submitList(emptyList())
            rvDevices?.visibility = View.GONE
            tvDiscoveredLabel?.visibility = View.GONE
            btnScan?.setText(R.string.load_paired_xprinters)
            updateConnectionUi()
        }
    }

    private fun setupDeviceList() {
        rvDevices?.layoutManager = LinearLayoutManager(requireContext())
        deviceAdapter = DeviceAdapter().also { adapter ->
            adapter.onItemClick = ::pairPrinter
        }
        rvDevices?.adapter = deviceAdapter
        rvPrintQueue?.layoutManager = LinearLayoutManager(requireContext())
        rvPrintQueue?.isNestedScrollingEnabled = false
        printQueueAdapter = JobAdapter(onCancel = ::confirmCancelPrint, onRetry = ::confirmRetryPrint)
        rvPrintQueue?.adapter = printQueueAdapter
    }

    private fun observePrintQueue() {
        database.printJobDao().getRecentByStatuses(
            statuses = listOf(
                PrintStatus.PENDING,
                PrintStatus.PRINTING,
                PrintStatus.FAILED,
                PrintStatus.DONE,
                PrintStatus.CANCELLED
            ),
            limit = PRINT_HISTORY_LIMIT
        ).observe(viewLifecycleOwner) { jobs ->
            val items = jobs.orEmpty()
            printQueueAdapter?.submitList(items)
            tvPrintQueueEmpty?.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            rvPrintQueue?.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun confirmCancelPrint(job: PrintJob) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.job_cancel_title)
            .setMessage(getString(R.string.job_cancel_message, job.nama))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.job_cancel_confirm) { _, _ -> cancelPrint(job) }
            .showWithBoxedButtons(destructive = true)
    }

    private fun cancelPrint(job: PrintJob) {
        viewLifecycleOwner.lifecycleScope.launch {
            val changed = withContext(Dispatchers.IO) {
                database.printJobDao().updateStatusIfCurrent(
                    id = job.id,
                    expectedStatus = PrintStatus.PENDING,
                    newStatus = PrintStatus.CANCELLED,
                    error = null,
                    updatedAt = Date()
                ).also { database.printJobDao().pruneHistory() }
            }
            val message = if (changed == 1) {
                R.string.job_cancel_success
            } else {
                R.string.job_cancel_unavailable
            }
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmRetryPrint(job: PrintJob) {
        val isPdf = job.labelLayout == ShippingLabelPdf.JOB_LAYOUT
        val message = if (isPdf) {
            getString(R.string.job_retry_message_pdf, job.nama)
        } else {
            getString(R.string.job_retry_message, job.nama, job.qty.coerceAtLeast(1))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.job_retry_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.job_retry_confirm) { _, _ -> retryPrint(job) }
            .showWithBoxedButtons()
    }

    /** Sends a failed or cancelled job back to the queue; a PDF must still be readable. */
    private fun retryPrint(job: PrintJob) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val pdfReadable = withContext(Dispatchers.IO) {
                val uri = job.documentUri?.let(android.net.Uri::parse)
                job.labelLayout != ShippingLabelPdf.JOB_LAYOUT || uri != null && runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                }.getOrDefault(false)
            }
            if (!pdfReadable) {
                Toast.makeText(context, R.string.pdf_receipt_file_unavailable, Toast.LENGTH_LONG).show()
                return@launch
            }
            val changed = withContext(Dispatchers.IO) {
                database.printJobDao().requeue(job.id).also { changed ->
                    if (changed == 1) {
                        database.printLogDao().insert(
                            PrintLog(printJobId = job.id, action = LogAction.QUEUED, message = "Cetak ulang dari riwayat")
                        )
                    }
                }
            }
            if (changed != 1) {
                Toast.makeText(context, R.string.job_retry_unavailable, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val intent = android.content.Intent(context, PrintForegroundService::class.java).apply {
                action = PrintForegroundService.ACTION_ENQUEUE
            }
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
            val connected = xPrinterManager.connectionStateLive.value == XPrinterBluetoothManager.STATE_CONNECTED
            Toast.makeText(
                context,
                if (connected) R.string.job_retry_success else R.string.job_retry_waiting_printer,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun observePrinterConfig() {
        database.printerConfigDao().getConfig().observe(viewLifecycleOwner) { config ->
            savedPrinter = config?.takeIf { it.printerType == TYPE_XPRINTER }
            if (config == null) {
                tvPrinterName?.setText(R.string.printer_not_paired)
                tvPrinterMac?.text = "—"
                tvPrinterModel?.text = "—"
                btnForgetPrinter?.visibility = View.GONE
                btnReconnectPrinter?.visibility = View.GONE
                return@observe
            }
            if (config.printerType != TYPE_XPRINTER) {
                requireContext().getSharedPreferences("niimbot_prefs", android.content.Context.MODE_PRIVATE)
                    .edit()
                    .remove("printer_mac")
                    .remove("printer_name")
                    .putString("printer_type", TYPE_XPRINTER)
                    .putInt("printer_dpi", 203)
                    .apply()
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    database.printerConfigDao().clear()
                }
                xPrinterManager.disconnect()
                return@observe
            }
            selectedChoice = PrinterChoice.from(config.printerDpi)
            printerTypeDropdown.setText(selectedChoice.label, false)
            tvPrinterName?.text = config.name
            tvPrinterMac?.text = config.macAddress ?: "—"
            tvPrinterModel?.text = config.model
            btnForgetPrinter?.visibility = if (config.macAddress != null) View.VISIBLE else View.GONE
            btnScan?.setText(R.string.load_paired_xprinters)
            updateConnectionUi()
        }
    }

    private fun observeConnectionState() {
        xPrinterManager.connectionStateLive.observe(viewLifecycleOwner) { updateConnectionUi() }
    }

    private fun updateConnectionUi() {
        val state = xPrinterManager.connectionStateLive.value ?: XPrinterBluetoothManager.STATE_DISCONNECTED
        val connectedState = XPrinterBluetoothManager.STATE_CONNECTED
        val connectingState = XPrinterBluetoothManager.STATE_CONNECTING
        tvConnectionStatus?.text = when (state) {
            connectedState -> getString(R.string.printer_connected)
            connectingState -> getString(R.string.printer_connecting)
            else -> getString(R.string.printer_disconnected)
        }
        btnTestPrint?.isEnabled = state == connectedState
        // Reconnecting is manual only: show the button while a saved printer is not connected.
        btnReconnectPrinter?.visibility =
            if (savedPrinter?.macAddress != null && state != connectedState) View.VISIBLE else View.GONE
        btnReconnectPrinter?.isEnabled = state != connectingState
        // Forgetting mid-connect would let the pending connect finish on the forgotten printer.
        btnForgetPrinter?.isEnabled = state != connectingState
        tvBattery?.setText(R.string.printer_battery_unavailable)
    }

    private fun setupClickListeners() {
        btnScan?.setOnClickListener {
            loadPairedXPrinters()
        }
        btnTestPrint?.setOnClickListener {
            val intent = android.content.Intent(requireContext(), PrintForegroundService::class.java).apply {
                action = PrintForegroundService.ACTION_TEST_PRINT
                putExtra(PrintForegroundService.EXTRA_TEST_DATA, "UJI DARI APLIKASI")
            }
            androidx.core.content.ContextCompat.startForegroundService(requireContext(), intent)
        }
        btnForgetPrinter?.setOnClickListener { forgetPrinter() }
        btnReconnectPrinter?.setOnClickListener { reconnectSavedPrinter() }
    }

    @SuppressLint("MissingPermission")
    private fun loadPairedXPrinters() {
        progressBar?.visibility = View.GONE
        val devices = xPrinterManager.pairedDevices()
        showDevices(devices)
        if (devices.isEmpty()) {
            Toast.makeText(requireContext(), R.string.xprinter_pair_in_android_settings, Toast.LENGTH_LONG).show()
        }
    }

    private fun showDevices(devices: List<BluetoothDevice>) {
        deviceAdapter?.submitList(devices)
        val visible = devices.isNotEmpty()
        rvDevices?.visibility = if (visible) View.VISIBLE else View.GONE
        tvDiscoveredLabel?.visibility = if (visible) View.VISIBLE else View.GONE
        progressBar?.visibility = View.GONE
    }

    private fun pairPrinter(device: BluetoothDevice) {
        pairXPrinter(device)
    }

    @SuppressLint("MissingPermission")
    private fun pairXPrinter(device: BluetoothDevice) {
        xPrinterManager.connect(device.address) { success, error ->
            if (success) savePrinter(device, selectedChoice)
            showPairingResult(success, device.name, error)
        }
    }

    @SuppressLint("MissingPermission")
    private fun savePrinter(device: BluetoothDevice, choice: PrinterChoice) {
        val name = device.name ?: choice.label
        requireContext().getSharedPreferences("niimbot_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putString("printer_mac", device.address)
            .putString("printer_name", name)
            .putString("printer_type", choice.type)
            .putInt("printer_dpi", choice.dpi)
            .apply()
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            database.printerConfigDao().insert(
                PrinterConfig(
                    macAddress = device.address,
                    model = "XPrinter TSPL ${choice.dpi} DPI",
                    name = name,
                    printerType = choice.type,
                    printerDpi = choice.dpi,
                    isDefault = true
                )
            )
        }
    }

    private fun showPairingResult(success: Boolean, name: String?, error: String?) {
        activity?.runOnUiThread {
            val message = if (success) {
                getString(R.string.printer_pair_success, name ?: selectedChoice.label)
            } else {
                getString(R.string.printer_pair_failed, error ?: getString(R.string.unknown_error))
            }
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
        }
    }

    private fun reconnectSavedPrinter() {
        val printer = savedPrinter ?: return
        val mac = printer.macAddress ?: return
        btnReconnectPrinter?.isEnabled = false
        xPrinterManager.connect(mac) { success, error ->
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                updateConnectionUi()
                // Ignore the result if the printer was forgotten or replaced meanwhile.
                if (savedPrinter?.macAddress != mac) return@runOnUiThread
                val message = if (success) {
                    getString(R.string.printer_pair_success, printer.name)
                } else {
                    getString(R.string.printer_pair_failed, error ?: getString(R.string.unknown_error))
                }
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun forgetPrinter() {
        requireContext().getSharedPreferences("niimbot_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .remove("printer_mac")
            .remove("printer_name")
            .remove("printer_type")
            .remove("printer_dpi")
            .apply()
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { database.printerConfigDao().clear() }
        xPrinterManager.disconnect()
        Toast.makeText(requireContext(), R.string.printer_forgotten, Toast.LENGTH_SHORT).show()
    }

    private enum class PrinterChoice(val label: String, val type: String, val dpi: Int) {
        XPRINTER_203("XPrinter Bluetooth TSPL · 203 DPI", TYPE_XPRINTER, 203),
        XPRINTER_300("XPrinter Bluetooth TSPL · 300 DPI", TYPE_XPRINTER, 300);

        companion object {
            fun from(dpi: Int): PrinterChoice = when {
                dpi >= 300 -> XPRINTER_300
                else -> XPRINTER_203
            }
        }
    }

    private companion object {
        const val TYPE_XPRINTER = "XPRINTER"
        const val PRINT_HISTORY_LIMIT = 20
    }

}

class DeviceAdapter : RecyclerView.Adapter<DeviceAdapter.DeviceViewHolder>() {
    private var devices: List<BluetoothDevice> = emptyList()
    var onItemClick: ((BluetoothDevice) -> Unit)? = null

    fun submitList(newDevices: List<BluetoothDevice>) {
        devices = newDevices
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DeviceViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_device, parent, false)
        return DeviceViewHolder(view)
    }

    override fun onBindViewHolder(holder: DeviceViewHolder, position: Int) = holder.bind(devices[position])

    override fun getItemCount(): Int = devices.size

    inner class DeviceViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView = view.findViewById(R.id.tv_device_name)
        private val mac: TextView = view.findViewById(R.id.tv_device_mac)

        @SuppressLint("MissingPermission")
        fun bind(device: BluetoothDevice) {
            name.text = device.name ?: itemView.context.getString(R.string.unknown_device)
            mac.text = device.address
            itemView.setOnClickListener { onItemClick?.invoke(device) }
        }
    }
}

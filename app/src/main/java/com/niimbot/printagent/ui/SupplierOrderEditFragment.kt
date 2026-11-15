package com.niimbot.printagent.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosSupplierOrderInput
import com.niimbot.printagent.pos.PosSupplierOrderRules
import com.niimbot.printagent.pos.PosSupplierOrderStatus
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SupplierOrderEditFragment : Fragment() {
    @Inject lateinit var configStore: IntegrationConfigStore
    @Inject lateinit var posApiClient: PosApiClient

    private val orderId: Long? by lazy {
        arguments?.takeIf { it.containsKey(ARG_ORDER_ID) }?.getLong(ARG_ORDER_ID)
    }
    private lateinit var form: View
    private lateinit var progress: ProgressBar
    private lateinit var errorPanel: View
    private lateinit var errorView: TextView
    private lateinit var retryButton: MaterialButton
    private lateinit var saveButton: MaterialButton
    private lateinit var backButton: View
    private lateinit var nameLayout: TextInputLayout
    private lateinit var quantityLayout: TextInputLayout
    private lateinit var statusLayout: TextInputLayout
    private lateinit var nameInput: EditText
    private lateinit var quantityInput: EditText
    private lateinit var statusInput: AutoCompleteTextView
    private val statusOptions = PosSupplierOrderStatus.entries
    private var statusLabels: List<String> = emptyList()
    private var formReady = false
    private var saving = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_supplier_order_edit, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        form = view.findViewById(R.id.scroll_supplier_order_form)
        progress = view.findViewById(R.id.progress_supplier_order_edit)
        errorPanel = view.findViewById(R.id.panel_supplier_order_edit_error)
        errorView = view.findViewById(R.id.tv_supplier_order_edit_error)
        retryButton = view.findViewById(R.id.btn_retry_supplier_order_edit)
        saveButton = view.findViewById(R.id.btn_supplier_order_edit_save)
        backButton = view.findViewById(R.id.btn_supplier_order_edit_back)
        nameLayout = view.findViewById(R.id.layout_supplier_order_name)
        quantityLayout = view.findViewById(R.id.layout_supplier_order_quantity)
        statusLayout = view.findViewById(R.id.layout_supplier_order_status)
        nameInput = view.findViewById(R.id.et_supplier_order_name)
        quantityInput = view.findViewById(R.id.et_supplier_order_quantity)
        statusInput = view.findViewById(R.id.act_supplier_order_status)
        view.findViewById<TextView>(R.id.tv_supplier_order_edit_title).setText(
            if (orderId == null) R.string.supplier_order_add_title else R.string.supplier_order_edit_title
        )
        statusLabels = statusOptions.map(::statusLabel)
        statusInput.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, statusLabels))
        backButton.setOnClickListener { parentFragmentManager.popBackStack() }
        saveButton.setOnClickListener { validateAndSave() }
        retryButton.setOnClickListener { loadOrder() }

        if (savedInstanceState?.getBoolean(STATE_READY) == true) {
            nameInput.setText(savedInstanceState.getString(STATE_NAME))
            quantityInput.setText(savedInstanceState.getString(STATE_QUANTITY))
            statusInput.setText(savedInstanceState.getString(STATE_STATUS), false)
            showForm()
        } else if (orderId == null) {
            statusInput.setText(statusLabel(PosSupplierOrderStatus.PENDING), false)
            showForm()
        } else {
            loadOrder()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_READY, formReady)
        if (formReady) {
            outState.putString(STATE_NAME, nameInput.text.toString())
            outState.putString(STATE_QUANTITY, quantityInput.text.toString())
            outState.putString(STATE_STATUS, statusInput.text.toString())
        }
    }

    private fun loadOrder() {
        val id = orderId ?: return
        val token = configStore.getAccessToken()
        if (token.isNullOrBlank()) {
            showError(getString(R.string.pos_login_required))
            return
        }
        formReady = false
        form.visibility = View.GONE
        errorPanel.visibility = View.GONE
        progress.visibility = View.VISIBLE
        saveButton.isEnabled = false
        retryButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = posApiClient.getSupplierOrder(configStore.getBaseUrl(), token, id)) {
                is PosApiResult.Success -> {
                    nameInput.setText(result.value.namaBarang)
                    quantityInput.setText(result.value.jumlahBarang.toString())
                    val status = PosSupplierOrderStatus.fromApi(result.value.status)
                    statusInput.setText(status?.let(::statusLabel).orEmpty(), false)
                    showForm()
                }
                PosApiResult.NotFound -> returnToOrders(R.string.supplier_order_not_found)
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    showError(getString(R.string.pos_session_expired))
                }
                is PosApiResult.Failure -> showError(result.message)
            }
        }
    }

    private fun validateAndSave() {
        if (!formReady || saving) return
        nameLayout.error = null
        quantityLayout.error = null
        statusLayout.error = null
        val rawName = nameInput.text.toString()
        val name = PosSupplierOrderRules.normalizeName(rawName)
        val quantity = PosSupplierOrderRules.parsePositiveQuantity(quantityInput.text.toString())
        val status = statusOptions.getOrNull(statusLabels.indexOf(statusInput.text.toString()))?.apiValue
        if (name == null) {
            nameLayout.error = getString(
                if (rawName.trim().isEmpty()) R.string.supplier_order_name_required
                else R.string.supplier_order_name_too_long
            )
        }
        if (quantity == null) quantityLayout.error = getString(R.string.supplier_order_quantity_invalid)
        if (status == null) statusLayout.error = getString(R.string.supplier_order_status_invalid)
        if (name == null || quantity == null || status == null) return
        saveOrder(PosSupplierOrderInput(name, quantity, status))
    }

    private fun saveOrder(input: PosSupplierOrderInput) {
        val token = configStore.getAccessToken()
        if (token.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        setSaving(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val id = orderId
            val result = if (id == null) {
                posApiClient.createSupplierOrder(configStore.getBaseUrl(), token, input)
            } else {
                posApiClient.updateSupplierOrder(configStore.getBaseUrl(), token, id, input)
            }
            setSaving(false)
            when (result) {
                is PosApiResult.Success -> returnToOrders(
                    if (id == null) R.string.supplier_order_create_success
                    else R.string.supplier_order_update_success
                )
                PosApiResult.NotFound -> returnToOrders(R.string.supplier_order_not_found)
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    Toast.makeText(requireContext(), R.string.pos_session_expired, Toast.LENGTH_LONG).show()
                }
                is PosApiResult.Failure -> Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setSaving(busy: Boolean) {
        saving = busy
        saveButton.isEnabled = !busy
        backButton.isEnabled = !busy
        nameLayout.isEnabled = !busy
        quantityLayout.isEnabled = !busy
        statusLayout.isEnabled = !busy
        progress.visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun showForm() {
        formReady = true
        form.visibility = View.VISIBLE
        errorPanel.visibility = View.GONE
        progress.visibility = View.GONE
        saveButton.isEnabled = true
        retryButton.isEnabled = true
    }

    private fun showError(message: String) {
        formReady = false
        form.visibility = View.GONE
        progress.visibility = View.GONE
        saveButton.isEnabled = false
        errorView.text = message
        errorPanel.visibility = View.VISIBLE
        retryButton.isEnabled = true
    }

    private fun returnToOrders(messageRes: Int) {
        Toast.makeText(requireContext(), messageRes, Toast.LENGTH_LONG).show()
        parentFragmentManager.popBackStack()
    }

    private fun statusLabel(status: PosSupplierOrderStatus): String = getString(
        when (status) {
            PosSupplierOrderStatus.PENDING -> R.string.supplier_order_status_pending
            PosSupplierOrderStatus.ORDERED -> R.string.supplier_order_status_ordered
            PosSupplierOrderStatus.RECEIVED -> R.string.supplier_order_status_received
            PosSupplierOrderStatus.CANCELLED -> R.string.supplier_order_status_cancelled
        }
    )

    companion object {
        private const val ARG_ORDER_ID = "supplier_order_id"
        private const val STATE_READY = "supplier_order_ready"
        private const val STATE_NAME = "supplier_order_name"
        private const val STATE_QUANTITY = "supplier_order_quantity"
        private const val STATE_STATUS = "supplier_order_status"

        fun newInstance(orderId: Long?) = SupplierOrderEditFragment().apply {
            arguments = Bundle().apply { orderId?.let { putLong(ARG_ORDER_ID, it) } }
        }
    }
}

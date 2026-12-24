package com.niimbot.printagent.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosIdentity
import com.niimbot.printagent.pos.PosProductRules
import com.niimbot.printagent.update.InstalledAppVersion
import com.niimbot.printagent.util.AppLanguage
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@AndroidEntryPoint
class SettingsFragment : Fragment() {

    @javax.inject.Inject
    lateinit var integrationConfigStore: IntegrationConfigStore

    @javax.inject.Inject
    lateinit var posApiClient: PosApiClient

    private var etPosBaseUrl: EditText? = null
    private var etPosUsername: EditText? = null
    private var etPosPassword: EditText? = null
    private var posLoginForm: View? = null
    private var posAuthenticatedPanel: View? = null
    private var tvPosIdentity: TextView? = null
    private var btnPosLogin: Button? = null
    private var btnTestPosConnection: Button? = null
    private var btnPosLogout: Button? = null
    private var btnActivityLogs: Button? = null
    private var tvAppVersion: TextView? = null
    private var btnCheckAppUpdate: Button? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        bindViews(view)
        bindAppearance(view)
        setupClickListeners()
        loadSettings()
    }

    private fun bindViews(view: View) {
        etPosBaseUrl = view.findViewById(R.id.et_pos_base_url)
        etPosUsername = view.findViewById(R.id.et_pos_username)
        etPosPassword = view.findViewById(R.id.et_pos_password)
        posLoginForm = view.findViewById(R.id.pos_login_form)
        posAuthenticatedPanel = view.findViewById(R.id.pos_authenticated_panel)
        tvPosIdentity = view.findViewById(R.id.tv_pos_identity)
        btnPosLogin = view.findViewById(R.id.btn_pos_login)
        btnTestPosConnection = view.findViewById(R.id.btn_test_pos_connection)
        btnPosLogout = view.findViewById(R.id.btn_pos_logout)
        btnActivityLogs = view.findViewById(R.id.btn_activity_logs)
        tvAppVersion = view.findViewById(R.id.tv_app_version)
        btnCheckAppUpdate = view.findViewById(R.id.btn_check_app_update)
    }

    /** Text size and language chips; a change is saved and the screen is rebuilt to apply it. */
    private fun bindAppearance(view: View) {
        val context = requireContext()
        val sizeGroup = view.findViewById<ChipGroup>(R.id.chips_text_size)
        val currentScale = AppAppearance.textScale(context)
        val sizeLabels = listOf(
            R.string.appearance_text_size_small,
            R.string.appearance_text_size_normal,
            R.string.appearance_text_size_large,
            R.string.appearance_text_size_extra_large
        )
        AppAppearance.TEXT_SCALES.forEachIndexed { index, scale ->
            sizeGroup.addView(appearanceChip(getString(sizeLabels[index])).apply {
                isChecked = scale == currentScale
                setOnClickListener {
                    if (scale != AppAppearance.textScale(context)) {
                        AppAppearance.setTextScale(context, scale)
                        requireActivity().recreate()
                    }
                }
            })
        }
        view.findViewById<TextView>(R.id.tv_text_size_preview).text = getString(
            R.string.appearance_text_size_current,
            "${(currentScale * 100).toInt()}%"
        )

        val languageGroup = view.findViewById<ChipGroup>(R.id.chips_language)
        val currentLanguage = AppAppearance.language(context)
        val languages = listOf(
            AppLanguage.INDONESIAN to R.string.language_indonesian,
            AppLanguage.ENGLISH to R.string.language_english
        )
        languages.forEach { (code, label) ->
            languageGroup.addView(appearanceChip(getString(label)).apply {
                isChecked = code == currentLanguage
                setOnClickListener {
                    if (code != AppAppearance.language(context)) {
                        AppAppearance.setLanguage(context, code)
                        requireActivity().recreate()
                    }
                }
            })
        }
    }

    private fun appearanceChip(label: String): Chip {
        val context = requireContext()
        return Chip(context, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId()
            text = label
            isCheckable = true
            isCheckedIconVisible = false
            chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.price_list_chip_background)
            setTextColor(ContextCompat.getColorStateList(context, R.color.price_list_chip_text))
            chipStrokeWidth = resources.displayMetrics.density
            chipStrokeColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.list_border))
        }
    }

    private fun loadSettings() {
        etPosBaseUrl?.setText(integrationConfigStore.getBaseUrl())
        showIdentity(integrationConfigStore.getIdentity())
        tvAppVersion?.text = getString(
            R.string.app_update_current_version,
            InstalledAppVersion.name(requireContext()),
            InstalledAppVersion.code(requireContext())
        )
    }

    private fun setupClickListeners() {
        btnPosLogin?.setOnClickListener { loginPos() }
        btnTestPosConnection?.setOnClickListener { testPosConnection() }
        btnPosLogout?.setOnClickListener { logoutPos() }
        btnActivityLogs?.setOnClickListener { openActivityLogs() }
        btnCheckAppUpdate?.setOnClickListener {
            (activity as? MainActivity)?.checkForAppUpdate(manual = true)
        }

    }

    private fun validatedBaseUrl(): String? {
        val baseUrl = PosProductRules.normalizeBaseUrl(etPosBaseUrl?.text.toString())
        if (baseUrl.toHttpUrlOrNull() == null) {
            etPosBaseUrl?.error = getString(R.string.pos_url_invalid)
            return null
        }
        etPosBaseUrl?.error = null
        return baseUrl
    }

    private fun loginPos() {
        val baseUrl = validatedBaseUrl() ?: return
        val username = etPosUsername?.text?.toString()?.trim().orEmpty()
        val password = etPosPassword?.text?.toString().orEmpty()
        if (username.isBlank()) {
            etPosUsername?.error = getString(R.string.pos_username_required)
            return
        }
        if (password.isBlank()) {
            etPosPassword?.error = getString(R.string.pos_password_required)
            return
        }
        setPosBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val login = try {
                posApiClient.login(baseUrl, username, password)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PosApiResult.Failure(error.message ?: getString(R.string.pos_request_failed))
            }
            etPosPassword?.text?.clear()
            val message = when (login) {
                is PosApiResult.Success -> finishLogin(baseUrl, login.value.accessToken)
                is PosApiResult.Failure -> login.message
                PosApiResult.SessionExpired -> getString(R.string.pos_session_expired)
                PosApiResult.NotFound -> getString(R.string.pos_request_failed)
            }
            if (!viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            setPosBusy(false)
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
        }
    }

    private suspend fun finishLogin(baseUrl: String, accessToken: String): String {
        return when (val me = posApiClient.me(baseUrl, accessToken)) {
            is PosApiResult.Success -> {
                integrationConfigStore.setBaseUrl(baseUrl)
                integrationConfigStore.setAuthenticatedSession(accessToken, me.value)
                showIdentity(me.value)
                getString(R.string.pos_login_success)
            }
            is PosApiResult.Failure -> me.message
            PosApiResult.SessionExpired -> {
                expireSession()
                getString(R.string.pos_session_expired)
            }
            PosApiResult.NotFound -> getString(R.string.pos_request_failed)
        }
    }

    private fun testPosConnection() {
        val baseUrl = validatedBaseUrl() ?: return
        val accessToken = integrationConfigStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        setPosBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = try {
                posApiClient.testConnection(baseUrl, accessToken)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PosApiResult.Failure(error.message ?: getString(R.string.pos_request_failed))
            }
            val message = when (result) {
                is PosApiResult.Success -> {
                    integrationConfigStore.setBaseUrl(baseUrl)
                    integrationConfigStore.setAuthenticatedSession(accessToken, result.value)
                    showIdentity(result.value)
                    getString(R.string.pos_test_success)
                }
                PosApiResult.SessionExpired -> {
                    expireSession()
                    getString(R.string.pos_session_expired)
                }
                is PosApiResult.Failure -> result.message
                PosApiResult.NotFound -> getString(R.string.pos_request_failed)
            }
            if (!viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            setPosBusy(false)
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
        }
    }

    private fun logoutPos() {
        integrationConfigStore.clearSession()
        etPosPassword?.text?.clear()
        showIdentity(null)
        Toast.makeText(requireContext(), R.string.pos_logout_success, Toast.LENGTH_SHORT).show()
    }

    private fun openActivityLogs() {
        if (!integrationConfigStore.hasAccessToken()) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, ActivityLogFragment())
            .addToBackStack("activity_logs")
            .commit()
    }

    private fun expireSession() {
        integrationConfigStore.clearSession()
        showIdentity(null)
    }

    private fun showIdentity(identity: PosIdentity?) {
        tvPosIdentity?.text = identity?.let {
            getString(R.string.pos_authenticated_identity, it.username, it.role)
        } ?: getString(R.string.pos_not_authenticated)
        posLoginForm?.visibility = if (identity == null) View.VISIBLE else View.GONE
        posAuthenticatedPanel?.visibility = if (identity == null) View.GONE else View.VISIBLE
        btnPosLogout?.isEnabled = identity != null
        btnTestPosConnection?.isEnabled = identity != null
        btnActivityLogs?.isEnabled = identity != null
    }

    private fun setPosBusy(busy: Boolean) {
        btnPosLogin?.isEnabled = !busy
        btnPosLogout?.isEnabled = !busy && integrationConfigStore.hasAccessToken()
        btnTestPosConnection?.isEnabled = !busy && integrationConfigStore.hasAccessToken()
        btnActivityLogs?.isEnabled = !busy && integrationConfigStore.hasAccessToken()
    }

    override fun onDestroyView() {
        etPosPassword?.text?.clear()
        etPosBaseUrl = null
        etPosUsername = null
        etPosPassword = null
        posLoginForm = null
        posAuthenticatedPanel = null
        tvPosIdentity = null
        btnPosLogin = null
        btnTestPosConnection = null
        btnPosLogout = null
        btnActivityLogs = null
        tvAppVersion = null
        btnCheckAppUpdate = null
        super.onDestroyView()
    }
}

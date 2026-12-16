package com.mhx.panel.ui

import android.app.Application
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class MhxUiState(
    val licenseKey: String = "",
    val loading: Boolean = false,
    val tier: String? = null,
    val message: String = "Enter your license key to continue."
)

class MhxViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(MhxUiState())
    val state: StateFlow<MhxUiState> = _state

    fun onKeyChanged(value: String) { _state.value = _state.value.copy(licenseKey = value) }

    fun validateLicense() = viewModelScope.launch {
        val key = _state.value.licenseKey.trim()
        if (key.length < 8) {
            _state.value = _state.value.copy(message = "Enter a valid license key.")
            return@launch
        }
        _state.value = _state.value.copy(loading = true, message = "Verifying license…")
        try {
            val app = getApplication<Application>()
            if (FirebaseApp.getApps(app).isEmpty()) {
                _state.value = _state.value.copy(loading = false, message = "Firebase is not configured in this build.")
                return@launch
            }
            // validateLicense requires a signed-in user
            val auth = FirebaseAuth.getInstance()
            if (auth.currentUser == null) auth.signInAnonymously().await()
            val deviceId = Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
            val result = FirebaseFunctions.getInstance()
                .getHttpsCallable("validateLicense")
                .call(mapOf("licenseKey" to key, "deviceId" to deviceId))
                .await()
            val data = result.data as? Map<*, *>
            val tier = data?.get("tier") as? String
            _state.value = _state.value.copy(
                loading = false,
                tier = tier,
                message = if (tier != null) "License activated." else "License was not accepted."
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(loading = false, message = e.localizedMessage ?: "Unable to verify license.")
        }
    }
}

package app.cslan.install.common.presentation.settings

import android.app.Application
import android.content.pm.PackageManager
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.cslan.core.data.local.dataStore
import app.cslan.install.R
import app.cslan.install.common.install.ShizukuController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class ShizukuSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    val enabled = context.dataStore.data.map { it[ShizukuController.enabledKey] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _status = MutableStateFlow(ShizukuController.status(context))
    val status: kotlinx.coroutines.flow.StateFlow<ShizukuController.Status> = _status.asStateFlow()
    private val _message = MutableStateFlow<Int?>(null)
    val message = _message.asStateFlow()
    private var requesting = false
    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val dead = Shizuku.OnBinderDeadListener { refresh() }
    private val permission = Shizuku.OnRequestPermissionResultListener { code, grant ->
        if (code == ShizukuController.PERMISSION_REQUEST && requesting) {
            requesting = false
            refresh()
            if (grant == PackageManager.PERMISSION_GRANTED) setEnabled(true)
            else _message.value = R.string.tv_shizuku_denied
        }
    }

    init {
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
    }

    fun refresh() { _status.value = ShizukuController.status(context) }

    fun toggle() {
        _message.value = null
        refresh()
        if (enabled.value) {
            setEnabled(false)
        } else when (status.value) {
            ShizukuController.Status.Ready -> setEnabled(true)
            ShizukuController.Status.PermissionRequired -> {
                if (requesting) return
                requesting = true
                try {
                    Shizuku.requestPermission(ShizukuController.PERMISSION_REQUEST)
                } catch (_: Exception) {
                    requesting = false
                    _message.value = R.string.tv_shizuku_error
                }
            }
            else -> Unit
        }
    }

    private fun setEnabled(value: Boolean) {
        viewModelScope.launch { context.dataStore.edit { it[ShizukuController.enabledKey] = value } }
    }

    override fun onCleared() {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(permission)
    }
}

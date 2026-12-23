package hu.xtn.nova.ui

import android.app.Activity
import android.app.KeyguardManager
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import hu.xtn.nova.R
import hu.xtn.nova.data.AppLock

/** Lives as long as the process, which starts locked. */
private object LockState {
    var isLocked by mutableStateOf(true)
    var leftAt: Long? = null
}

/** Shows [content] only after the fingerprint or PIN of the phone was given. */
@Composable
fun LockGate(lock: AppLock, content: @Composable () -> Unit) {
    val activity = LocalActivity.current
    val isSecure = LocalContext.current.getSystemService(KeyguardManager::class.java).isDeviceSecure
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) LockState.leftAt = SystemClock.elapsedRealtime()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        LockState.leftAt?.let { if (SystemClock.elapsedRealtime() - it >= lock.afterMs) LockState.isLocked = true }
        LockState.leftAt = null
    }
    val saved = rememberSaveableStateHolder()
    if (lock != AppLock.OFF && isSecure && LockState.isLocked) LockScreen { LockState.isLocked = false }
    else saved.SaveableStateProvider("content", content)
}

@Suppress("DEPRECATION") // its successor needs another library for the same question
@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) onUnlock() }
    val ask = {
        context.getSystemService(KeyguardManager::class.java)
            .createConfirmDeviceCredentialIntent(context.getString(R.string.app_name), null)?.let(launcher::launch)
        Unit
    }
    LifecycleEventEffect(Lifecycle.Event.ON_CREATE) { ask() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp))
            FilledTonalButton(ask) { Text(stringResource(R.string.unlock)) }
        }
    }
}

package hu.xtn.nova.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import hu.xtn.nova.container
import hu.xtn.nova.ui.conversation.start

/** Asks for what is needed to be told about messages, once after signing in. Android remembers a refusal. */
@SuppressLint("BatteryLife") // the connection has to survive while the phone sleeps, there is no push service
@Composable
fun AskForPermissions() {
    val context = LocalContext.current
    var isAsked by rememberSaveable { mutableStateOf(false) }
    val askForBattery = {
        val power = context.getSystemService(PowerManager::class.java)
        val isWanted = context.container.settings.settings.value.staysConnected
        if (isWanted && !power.isIgnoringBatteryOptimizations(context.packageName)) {
            context.start(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", context.packageName, null)))
        }
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askForBattery() }
    LaunchedEffect(Unit) {
        if (isAsked) return@LaunchedEffect
        isAsked = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else askForBattery()
    }
}

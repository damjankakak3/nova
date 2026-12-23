package hu.xtn.nova.notification

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import hu.xtn.nova.R
import hu.xtn.nova.connection.KeepAliveAlarm
import hu.xtn.nova.connection.describe
import hu.xtn.nova.container
import hu.xtn.nova.ui.MainActivity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/** While it runs, Android does not stop the process and its connection to the server. Its notification shows how that is going. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionService : Service() {
    override fun onBind(intent: Intent?) = null

    private val scope = MainScope()

    override fun onCreate() {
        Notifications.createChannels(this)
        val state = container.session.flatMapLatest { it?.client?.state ?: emptyFlow() }
        scope.launch {
            combine(state, container.network.network) { connection, network -> connection.describe(this@ConnectionService, network) }
                .distinctUntilChanged().collect { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it)) }
        }
        KeepAliveAlarm.schedule(this)
    }

    override fun onDestroy() {
        scope.cancel()
        KeepAliveAlarm.cancel(this)
    }

    private fun notification(status: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notifications.CONNECTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(status)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        val status = container.session.value?.client?.state?.value?.describe(this, container.network.network.value).orEmpty()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(status), type)
        if (container.session.value == null) stopSelf() // restarted by Android after signing out
        return START_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 2

        /** Starts or stops the service. */
        fun update(context: Context, isWanted: Boolean) {
            val intent = Intent(context, ConnectionService::class.java)
            if (!isWanted) {
                context.stopService(intent)
                return
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (failure: IllegalStateException) {
                // Android does not allow it from the background. The next time the app is opened it will.
                Log.i("Nova", "cannot stay connected in the background yet", failure)
            }
        }
    }
}

/** Reconnects after the phone was restarted or the app was updated. The application object does the work. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) context.container
    }
}

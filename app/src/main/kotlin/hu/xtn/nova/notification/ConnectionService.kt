package hu.xtn.nova.notification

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
import hu.xtn.nova.container
import hu.xtn.nova.ui.MainActivity

/** Does nothing itself. While it runs, Android does not stop the process and its connection to the server. */
class ConnectionService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifications.createChannels(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, Notifications.CONNECTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.background_connection))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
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

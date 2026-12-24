package hu.xtn.nova.call

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import hu.xtn.nova.R
import hu.xtn.nova.container
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.notification.Notifications
import hu.xtn.nova.ui.calls.CallActivity
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile

/** Shows a call that rings over everything else, and one that goes on as an ongoing notification. */
object CallNotifications {
    const val ID = 3

    @SuppressLint("MissingPermission") // without it Android ignores the notification
    suspend fun accompany(context: Context, call: Call, database: NovaDatabase) {
        val manager = NotificationManagerCompat.from(context)
        val chat = database.chats().find(call.chatId)
        val name = chat?.title?.ifEmpty { null } ?: chat?.memberId?.let { database.contacts().find(it)?.displayName }?.ifEmpty { null }
            ?: context.getString(if (call.isGroup) R.string.group else R.string.unknown_person)
        val moments = call.state.map { it.phase to it.connectedAt }.distinctUntilChanged()
        try {
            moments.takeWhile { (phase) -> phase != CallPhase.ENDED }.collect { (phase, connectedAt) ->
                val notification = build(context, call, name, isRinging = phase == CallPhase.RINGING, connectedAt)
                if (phase == CallPhase.RINGING) manager.notify(ID, notification) else CallForegroundService.show(context, notification)
            }
        } finally {
            CallForegroundService.hide()
            manager.cancel(ID)
        }
    }

    private fun build(context: Context, call: Call, name: String, isRinging: Boolean, connectedAt: Long?): Notification {
        val person = Person.Builder().setName(name).setImportant(true).build()
        val open = PendingIntent.getActivity(context, 0, CallActivity.show(context), PendingIntent.FLAG_IMMUTABLE)
        val end = PendingIntent.getBroadcast(context, 0, Intent(context, CallEndReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val style = if (isRinging) {
            val answer = PendingIntent.getActivity(context, 1, CallActivity.answer(context, call.isVideo), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            NotificationCompat.CallStyle.forIncomingCall(person, end, answer)
        } else {
            NotificationCompat.CallStyle.forOngoingCall(person, end)
        }
        // An urgent notification would stay on top of the screen for as long as the call lasts.
        val builder = if (isRinging) {
            NotificationCompat.Builder(context, Notifications.CALLS).setFullScreenIntent(open, true).setPriority(NotificationCompat.PRIORITY_MAX)
        } else {
            NotificationCompat.Builder(context, Notifications.ONGOING_CALLS).setPriority(NotificationCompat.PRIORITY_LOW)
        }
        return builder
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style.setIsVideo(call.isVideo))
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setUsesChronometer(connectedAt != null).setShowWhen(connectedAt != null).setWhen(connectedAt ?: 0)
            .build()
    }
}

/** Declines or ends the call from its notification. */
class CallEndReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val calls = context.container.session.value?.calls ?: return
        val call = calls.current.value ?: return
        if (call.state.value.phase == CallPhase.RINGING) calls.decline() else call.hangUp()
    }
}

/** Lets a call go on, with its microphone and camera, while other apps are in front. */
class CallForegroundService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, CallNotifications.ID, checkNotNull(notification), types())
        running = this
        if (isOver) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = null
    }

    @SuppressLint("InlinedApi") // ServiceCompat leaves the types out before Android 10
    private fun types(): Int {
        fun typeIf(permission: String, type: Int) =
            if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) type else 0
        return ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or
            typeIf(android.Manifest.permission.RECORD_AUDIO, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) or
            typeIf(android.Manifest.permission.CAMERA, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
    }

    /** Android kills the app if a service is stopped before it was in the foreground, so it stops itself after that. */
    companion object {
        @Volatile private var notification: Notification? = null
        @Volatile private var isOver = false
        @Volatile private var running: CallForegroundService? = null

        fun show(context: Context, notification: Notification) {
            this.notification = notification
            isOver = false
            try {
                ContextCompat.startForegroundService(context, Intent(context, CallForegroundService::class.java))
            } catch (failure: IllegalStateException) {
                Log.w("Nova", "the call cannot go on in the background", failure)
            }
        }

        fun hide() {
            isOver = true
            running?.stopSelf()
        }
    }
}

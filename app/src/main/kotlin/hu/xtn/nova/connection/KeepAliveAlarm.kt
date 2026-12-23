package hu.xtn.nova.connection

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import hu.xtn.nova.container
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Has the connection checked while the phone sleeps. Ordinary timers stand still then. */
class KeepAliveAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = context.container.session.value ?: return
        schedule(context)
        session.client.wakeUp()
        val broadcast = goAsync() // keeps the phone awake until the server has answered
        MainScope().launch {
            delay(ANSWER_MS)
            broadcast.finish()
        }
    }

    companion object {
        /** Android does not let apps wake a sleeping phone more often. */
        private const val INTERVAL_MS = 9 * 60_000L
        private const val ANSWER_MS = 5_000L

        fun schedule(context: Context) = alarms(context)
            .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + INTERVAL_MS, intent(context))

        fun cancel(context: Context) = alarms(context).cancel(intent(context))

        private fun alarms(context: Context) = context.getSystemService(AlarmManager::class.java)
        private fun intent(context: Context) =
            PendingIntent.getBroadcast(context, 0, Intent(context, KeepAliveAlarm::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
}

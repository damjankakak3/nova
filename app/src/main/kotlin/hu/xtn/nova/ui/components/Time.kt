package hu.xtn.nova.ui.components

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import hu.xtn.nova.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()

/** The time of day, such as 14:05. */
fun formatTime(context: Context, at: Long): String = DateFormat.getTimeFormat(context).format(at)

/** For lists: the time today, the weekday within a week, otherwise the date. */
fun formatListTime(context: Context, at: Long): String {
    val daysAgo = ChronoUnit.DAYS.between(at.toLocalDate(), LocalDate.now())
    return when {
        daysAgo <= 0 -> formatTime(context, at)
        daysAgo == 1L -> context.getString(R.string.yesterday)
        daysAgo < 7 -> pattern("EEE", at)
        else -> formatDate(at)
    }
}

/** The date and the time of day. */
fun formatDateTime(context: Context, at: Long): String = formatDate(at) + " " + formatTime(context, at)

/** For the separators between the days of a conversation. */
fun formatDay(context: Context, date: LocalDate): String {
    val today = LocalDate.now()
    val skeleton = if (date.year == today.year) "EEEEdMMMM" else "yMMMMd"
    return when (date) {
        today -> context.getString(R.string.today)
        today.minusDays(1) -> context.getString(R.string.yesterday)
        else -> date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)))
    }
}

/** A length such as 1:05 or 1:02:03. */
fun formatDuration(milliseconds: Long): String = DateUtils.formatElapsedTime(milliseconds / 1000).removePrefix("0")

/** Such as 1×, or 1.5×. */
fun formatSpeed(speed: Float): String = "${speed.toString().removeSuffix(".0")}×"

private fun formatDate(at: Long): String =
    pattern(if (at.toLocalDate().year == LocalDate.now().year) "MMMd" else "yMMMd", at)

private fun pattern(skeleton: String, at: Long): String =
    DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton), at).toString()

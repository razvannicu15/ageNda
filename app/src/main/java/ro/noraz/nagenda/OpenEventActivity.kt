package ro.noraz.nagenda

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.CalendarContract
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Invisible hop for taps in the widget list (Android 14+ needs an explicit target):
 * event → open it; date → new event on that day; dot → the whole calendar.
 */
class OpenEventActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val day = intent.getLongExtra(EXTRA_ADD_DAY, -1L)
            val next = when {
                intent.getBooleanExtra(EXTRA_CALENDAR, false) -> Apps.calendarIntent(this)
                day >= 0 -> {
                    val zone = ZoneId.systemDefault()
                    val nine = LocalDate.ofEpochDay(day).atTime(9, 0)
                    val now = LocalDateTime.now(zone)
                    // today after 9:00 → next full hour, never a moment in the past
                    val start = if (nine.isAfter(now)) nine else now.truncatedTo(ChronoUnit.HOURS).plusHours(1)
                    val ms = start.atZone(zone).toInstant().toEpochMilli()
                    Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, ms)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, ms + 60 * 60 * 1000L)
                }
                else -> Intent(Intent.ACTION_VIEW, intent.data).also { v -> intent.extras?.let { v.putExtras(it) } }
            }
            startActivity(next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { android.util.Log.e("ageNda", "open", e) }
        finish()
    }

    companion object {
        const val EXTRA_ADD_DAY = "add_day"
        const val EXTRA_CALENDAR = "calendar"
    }
}

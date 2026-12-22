package ro.noraz.nagenda

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.view.Gravity
import android.widget.FrameLayout
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Mini home screen for the emulator check: shows one real widget, with sample events. */
class HostActivity : Activity() {
    private lateinit var host: AppWidgetHost

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val x = intent
        for (k in listOf("style", "size", "lang", "dot", "units")) x.getStringExtra(k)?.let { Prefs.put(this, k, it) }
        x.getStringExtra("place")?.let { Prefs.setPlace(this, it, 46.7489, 23.4870); Weather.refreshIfStale(this) }
        if (x.getBooleanExtra("seed", false)) seed()

        host = AppWidgetHost(this, 77).also { it.deleteHost() }
        host = AppWidgetHost(this, 77)
        val cls = when (x.getStringExtra("kind")) {
            "agenda" -> AgendaWidget::class.java
            "weather" -> WeatherWidget::class.java
            else -> ClockWidget::class.java
        }
        val mgr = AppWidgetManager.getInstance(this)
        val id = host.allocateAppWidgetId()
        val ok = mgr.bindAppWidgetIdIfAllowed(id, ComponentName(this, cls))
        android.util.Log.i("ageNdaTest", "bind ${cls.simpleName}: $ok")
        val root = FrameLayout(this)
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            if (x.getBooleanExtra("light", false)) intArrayOf(0xFF9DB8D6.toInt(), 0xFFE9D9C4.toInt())
            else intArrayOf(0xFF3A3A40.toInt(), 0xFF000000.toInt(), 0xFF2A2A2C.toInt()))
        setContentView(root)
        if (!ok) return
        val d = resources.displayMetrics.density
        val w = x.getIntExtra("w", 313); val h = x.getIntExtra("h", 540)
        val v = host.createView(this, id, mgr.getAppWidgetInfo(id))
        v.updateAppWidgetSize(Bundle(), w, h, w, h)
        root.addView(v, FrameLayout.LayoutParams((w * d).toInt(), (h * d).toInt(), Gravity.CENTER))
        AgendaWidget.updateAll(this)
    }

    override fun onStart() { super.onStart(); host.startListening() }

    private fun seed() {
        val z = ZoneId.systemDefault()
        val t = LocalDate.now()
        fun cal(name: String, owner: String, color: Int): Long {
            val acc = "test"; val type = CalendarContract.ACCOUNT_TYPE_LOCAL
            val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, acc)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, type).build()
            return ContentUris.parseId(contentResolver.insert(uri, ContentValues().apply {
                put("account_name", acc); put("account_type", type); put("name", name); put("calendar_displayName", name)
                put("calendar_color", color); put("calendar_access_level", 700); put("ownerAccount", owner)
                put("visible", 1); put("sync_events", 1); put("calendar_timezone", z.id)
            }) ?: Uri.EMPTY)
        }
        fun ev(c: Long, title: String, day: Int, from: LocalDateTime? = null, mins: Long = 60, loc: String? = null) {
            contentResolver.insert(CalendarContract.Events.CONTENT_URI, ContentValues().apply {
                put("calendar_id", c); put("title", title); loc?.let { put("eventLocation", it) }
                if (from == null) {
                    put("allDay", 1); put("eventTimezone", "UTC")
                    put("dtstart", t.plusDays(day.toLong()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
                    put("dtend", t.plusDays(day + 1L).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
                } else {
                    put("eventTimezone", z.id)
                    put("dtstart", from.atZone(z).toInstant().toEpochMilli())
                    put("dtend", from.plusMinutes(mins).atZone(z).toInstant().toEpochMilli())
                }
            })
        }
        val home = cal("Casa", "test", 0xFFD9AEFF.toInt())
        val work = cal("Personal", "test", 0xFF7BD148.toInt())
        val ro = cal("Sărbători RO", "ro.usa#holiday@group.v.calendar.google.com", 0xFFF44336.toInt())
        val en = cal("Holidays EN", "en.usa#holiday@group.v.calendar.google.com", 0xFF3F7CFF.toInt())
        if (intent.getBooleanExtra("timed", true)) {
            ev(work, "Ședință proiect", 0, LocalDateTime.now().minusMinutes(20), 90, "Sala 3")
            ev(work, "Dentist", 4, t.plusDays(4).atTime(10, 30), 45, "Str. Avram Iancu 12, Florești")
        }
        ev(home, "Deșeuri menajere", 1)
        ev(home, "Popescu Ion Vasile - zi de naștere", 1); ev(work, "Popescu Ion Vasile – Zi de naștere", 1)
        ev(home, "Ștefănuț Ionescu - zi de naștere", 2); ev(work, "Ştefănuţ Ionescu's birthday", 2)
        ev(home, "Deșeuri selective - Hârtie, Carton", 2)
        ev(ro, "Ziua Recunoștinței", 4); ev(en, "Thanksgiving Day", 4)
        ev(work, "Citire curent Luna", 5); ev(home, "abonament Claude", 5)
        ev(work, "Maria Exemplu", 8)
    }
}

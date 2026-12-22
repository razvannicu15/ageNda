package ro.noraz.nagenda

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZoneId

/** Widget 1: agenda only. */
open class AgendaWidget : AppWidgetProvider() {

    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) = updateAll(c)

    override fun onAppWidgetOptionsChanged(c: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) = updateAll(c)

    override fun onReceive(c: Context, intent: Intent) {
        super.onReceive(c, intent)
        when (intent.action) {
            ACTION_REFRESH -> { updateAll(c); Weather.refreshIfStale(c, force = true) }
            ACTION_TICK,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_DATE_CHANGED -> updateAll(c)
        }
    }

    override fun onEnabled(c: Context) = updateAll(c)

    override fun onDisabled(c: Context) {
        if (count(c) == 0) {
            CalendarWatchJob.cancel(c)
            WeatherJob.cancel(c)
            c.getSystemService(AlarmManager::class.java).cancel(tickIntent(c))
        }
    }

    companion object {
        const val ACTION_REFRESH = "ro.noraz.nagenda.REFRESH"
        const val ACTION_TICK = "ro.noraz.nagenda.TICK"

        private fun ids(c: Context, cls: Class<*>) =
            AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, cls))

        fun count(c: Context) = countOf(c, AgendaWidget::class.java) + countOf(c, ClockWidget::class.java) + countOf(c, WeatherWidget::class.java)
        fun countOf(c: Context, cls: Class<*>) = ids(c, cls).size

        /** [weather] = false when called right after a download attempt, so a failed one can't loop. */
        fun updateAll(c: Context, weather: Boolean = true) {
            val mgr = AppWidgetManager.getInstance(c)
            val agendaIds = ids(c, AgendaWidget::class.java)
            val clockIds = ids(c, ClockWidget::class.java)
            val weatherIds = ids(c, WeatherWidget::class.java)
            if (agendaIds.isEmpty() && clockIds.isEmpty() && weatherIds.isEmpty()) return
            val items = Agenda.items(c)
            agendaIds.forEach { safe { render(c, mgr, it, R.layout.widget_agenda, agenda = true, clock = false) } }
            clockIds.forEach { safe { render(c, mgr, it, R.layout.widget_clock, agenda = true, clock = true) } }
            weatherIds.forEach { safe { render(c, mgr, it, R.layout.widget_clockonly, agenda = false, clock = true) } }
            safe {
                @Suppress("DEPRECATION")
                mgr.notifyAppWidgetViewDataChanged(agendaIds + clockIds, R.id.list)
                schedule(c, items)
                if (clockIds.isNotEmpty() || weatherIds.isNotEmpty()) {
                    WeatherJob.ensure(c)
                    if (weather) Weather.refreshIfStale(c)
                }
            }
            Prefs.setLastRefresh(c, System.currentTimeMillis())
        }

        private inline fun safe(block: () -> Unit) {
            try { block() } catch (e: Exception) { android.util.Log.e("ageNda", "widget", e) }
        }

        fun refreshIntent(c: Context): PendingIntent = PendingIntent.getBroadcast(
            c, 3, Intent(c, AgendaWidget::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE,
        )

        private fun render(c: Context, mgr: AppWidgetManager, id: Int, layout: Int, agenda: Boolean, clock: Boolean) {
            val rv = RemoteViews(c.packageName, layout)
            if (agenda) renderAgenda(c, rv, id)
            if (clock) {
                val w = mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) // portrait width, dp
                val h = mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) // portrait height, dp
                // no room → no hourly row, rather than a clipped one
                val roomy = h == 0 || h >= (if (agenda) 330 else 200) * Prefs.textScale(c)
                renderClock(c, rv, if (w > 0) w else 300, roomy)
            }
            mgr.updateAppWidget(id, rv)
        }

        private fun renderAgenda(c: Context, rv: RemoteViews, id: Int) {
            val lc = Loc.ctx(c)
            val p = Palettes.of(c)

            rv.setInt(R.id.bg, "setColorFilter", p.bg)
            rv.setInt(R.id.bg, "setImageAlpha", p.bgAlpha)
            val svc = Intent(c, AgendaService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            rv.setRemoteAdapter(R.id.list, svc)
            rv.setEmptyView(R.id.list, R.id.empty)
            rv.setPendingIntentTemplate(
                R.id.list,
                PendingIntent.getActivity(
                    c, 10, Intent(c, OpenEventActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                ),
            )

            rv.setTextColor(R.id.empty, p.muted)
            if (Agenda.hasPerm(c)) {
                rv.setTextViewText(R.id.empty, lc.getString(R.string.empty_days, Prefs.days(c)))
                rv.setOnClickPendingIntent(R.id.empty, openCalendar(c))
            } else {
                rv.setTextViewText(R.id.empty, lc.getString(R.string.need_permission))
                rv.setOnClickPendingIntent(R.id.empty, openApp(c))
            }

        }

        /** Base sizes (dp) of the clock/weather texts; scaled by the "text size" setting. */
        val CLOCK_SIZES = mapOf(R.id.clock_date to 16f, R.id.wx_temp to 36f, R.id.wx_cond to 15f, R.id.wx_hilo to 14f)

        val HOUR_IDS = listOf(
            Triple(R.id.h0_t, R.id.h0_i, R.id.h0_v), Triple(R.id.h1_t, R.id.h1_i, R.id.h1_v),
            Triple(R.id.h2_t, R.id.h2_i, R.id.h2_v), Triple(R.id.h3_t, R.id.h3_i, R.id.h3_v),
            Triple(R.id.h4_t, R.id.h4_i, R.id.h4_v),
        )

        private fun renderClock(c: Context, rv: RemoteViews, width: Int, roomy: Boolean) {
            val f = Prefs.textScale(c)
            val hours = if (roomy && Prefs.hourly(c) && Weather.hasPlace(c)) Weather.hours(c) else emptyList()
            if (hours.size < HOUR_IDS.size) rv.setViewVisibility(R.id.hours, View.GONE)
            else {
                rv.setViewVisibility(R.id.hours, View.VISIBLE)
                HOUR_IDS.forEachIndexed { i, (t, ic, v) ->
                    val h = hours[i]
                    rv.setTextViewText(t, h.label)
                    rv.setImageViewResource(ic, Weather.icon(h.sym))
                    rv.setTextViewText(v, "${h.temp}°")
                    rv.setTextViewTextSize(t, android.util.TypedValue.COMPLEX_UNIT_DIP, 12f * f)
                    rv.setTextViewTextSize(v, android.util.TypedValue.COMPLEX_UNIT_DIP, 14f * f)
                }
            }
            CLOCK_SIZES.forEach { (id, sz) -> rv.setTextViewTextSize(id, android.util.TypedValue.COMPLEX_UNIT_DIP, sz * f) }
            rv.setOnClickPendingIntent(R.id.clock_date, openCalendar(c))

            val lc = Loc.ctx(c)
            val w = Weather.cached(c)
            val fit = ClockFit(c, width, w, Prefs.placeName(c))
            rv.setTextViewTextSize(R.id.clock_time, android.util.TypedValue.COMPLEX_UNIT_DIP, fit.timeSize)
            rv.setCharSequence(R.id.clock_date, "setFormat24Hour", fit.dateFormat)
            rv.setCharSequence(R.id.clock_date, "setFormat12Hour", fit.dateFormat)
            val unit = "°"
            if (!Weather.hasPlace(c)) {
                rv.setTextViewText(R.id.wx_temp, "—")
                rv.setTextViewText(R.id.wx_cond, lc.getString(R.string.wx_set_place))
                rv.setTextViewText(R.id.wx_hilo, "")
                rv.setViewVisibility(R.id.wx_icon, View.GONE)
                rv.setOnClickPendingIntent(R.id.wx_block, openApp(c))
            } else {
                if (w == null) {
                    rv.setTextViewText(R.id.wx_temp, "—")
                    rv.setTextViewText(R.id.wx_cond, lc.getString(R.string.wx_loading))
                    rv.setTextViewText(R.id.wx_hilo, Prefs.placeName(c))
                    rv.setViewVisibility(R.id.wx_icon, View.GONE)
                } else {
                    rv.setTextViewText(R.id.wx_temp, "${w.temp}$unit")
                    rv.setTextViewText(R.id.wx_cond, lc.getString(Weather.text(w.sym)))
                    rv.setTextViewText(R.id.wx_hilo, fit.hilo)
                    rv.setViewVisibility(R.id.wx_icon, View.VISIBLE)
                    rv.setImageViewResource(R.id.wx_icon, Weather.icon(w.sym))
                }
                val wx = openWeather(c)
                rv.setOnClickPendingIntent(R.id.wx_block, wx)
                rv.setOnClickPendingIntent(R.id.wx_hilo, wx)
            }
            rv.setOnClickPendingIntent(
                R.id.clock_time,
                PendingIntent.getActivity(
                    c, 20, Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        private fun openWeather(c: Context) = PendingIntent.getActivity(
            c, 21, Apps.weatherIntent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun openCalendar(c: Context): PendingIntent {
            // through our own activity, so the calendar app is looked up at tap time
            return PendingIntent.getActivity(
                c, 1, Intent(c, OpenEventActivity::class.java).putExtra(OpenEventActivity.EXTRA_CALENDAR, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private fun openApp(c: Context) = PendingIntent.getActivity(
            c, 4, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )

        private fun tickIntent(c: Context) = PendingIntent.getBroadcast(
            c, 5, Intent(c, AgendaWidget::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Refresh at midnight, when an event starts/ends, and whenever the calendar changes. */
        private fun schedule(c: Context, items: List<CalItem>) {
            CalendarWatchJob.schedule(c)
            val zone = ZoneId.systemDefault()
            val midnight = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 3_000
            // (no timed events → only midnight; never "now", or the alarm would re-arm itself forever)
            val next = minOf(midnight, Agenda.nextChange(items)?.plus(1_000) ?: midnight)
                .coerceAtLeast(System.currentTimeMillis() + 60_000)
            c.getSystemService(AlarmManager::class.java).setWindow(AlarmManager.RTC, next, 60_000, tickIntent(c))
        }
    }
}

/** Widget 2: clock + weather + agenda. Same behaviour, different layout. */
class ClockWidget : AgendaWidget()

/** Widget 3: clock + weather only. */
class WeatherWidget : AgendaWidget()

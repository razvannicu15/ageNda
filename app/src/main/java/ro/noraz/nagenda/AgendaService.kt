package ro.noraz.nagenda

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.provider.CalendarContract
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class AgendaService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val c: Context) : RemoteViewsFactory {
        private var rows: List<Row> = emptyList()
        private var pal: Palette = Palettes.of(c)
        private var f = 1f
        private var dot = "mid"

        override fun onCreate() {}

        override fun onDataSetChanged() {
            val token = Binder.clearCallingIdentity()
            try {
                rows = Agenda.rows(c)
                pal = Palettes.of(c)
                f = Prefs.textScale(c)
                dot = Prefs.dot(c)
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }

        override fun onDestroy() { rows = emptyList() }
        override fun getCount() = rows.size
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false

        override fun getViewAt(position: Int): RemoteViews {
            val rv = RemoteViews(c.packageName, R.layout.widget_row_event)
            val r = rows.getOrNull(position) ?: return rv
            val e = r.item
            val last = position == rows.lastIndex
            RowParts.LINES.forEach { (k, id) ->
                rv.setViewVisibility(id, if (k != dot) View.GONE else if (last || !r.last) View.INVISIBLE else View.VISIBLE)
                if (k == dot) {
                    rv.setInt(id, "setColorFilter", pal.lineRgb)
                    rv.setInt(id, "setImageAlpha", pal.lineAlpha)
                }
            }
            RowParts.DOTS.forEach { (k, id) ->
                rv.setViewVisibility(id, if (k == dot) View.VISIBLE else View.GONE)
                if (k == dot) rv.setInt(id, "setColorFilter", e.color)
            }

            val dip = android.util.TypedValue.COMPLEX_UNIT_DIP
            rv.setTextViewTextSize(R.id.date, dip, 12.5f * f)
            rv.setTextViewTextSize(R.id.title, dip, 17f * f)
            rv.setTextViewTextSize(R.id.sub, dip, 13.5f * f)
            rv.setTextViewText(R.id.date, if (r.first) r.date else "")
            rv.setTextColor(R.id.date, if (r.today) pal.accent else pal.muted)
            // today's events: medium weight
            rv.setTextViewText(R.id.title, if (r.today) android.text.SpannableString(e.title).apply {
                setSpan(android.text.style.TypefaceSpan("sans-serif-medium"), 0, length, 0)
            } else e.title)
            rv.setTextColor(R.id.title, pal.text)
            if (r.sub.isEmpty()) rv.setViewVisibility(R.id.sub, View.GONE)
            else {
                rv.setViewVisibility(R.id.sub, View.VISIBLE)
                rv.setTextViewText(R.id.sub, r.sub)
                rv.setTextColor(R.id.sub, if (r.ongoing) pal.accent else pal.muted)
            }

            val fill = Intent().apply {
                data = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
            }
            rv.setOnClickFillInIntent(R.id.row_event, fill)
            // date → new event on that day; dot → the whole calendar
            val day = maxOf(e.startDate, java.time.LocalDate.now()).toEpochDay()
            rv.setOnClickFillInIntent(R.id.date, Intent().putExtra(OpenEventActivity.EXTRA_ADD_DAY, day))
            val cal = Intent().putExtra(OpenEventActivity.EXTRA_CALENDAR, true)
            RowParts.DOTS.values.forEach { rv.setOnClickFillInIntent(it, cal) }
            return rv
        }
    }
}


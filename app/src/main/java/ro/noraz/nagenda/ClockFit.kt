package ro.noraz.nagenda

import android.content.Context
import android.content.res.Resources
import android.graphics.Paint
import android.graphics.Typeface
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Makes the clock/weather texts fit the widget's width: the time always stays on one line,
 * the date gets shorter and the place name is dropped when there's no room.
 */
class ClockFit(c: Context, widthDp: Int, w: Wx?, place: String) {
    val timeSize: Float
    val dateFormat: String
    val hilo: String

    init {
        val f = Prefs.textScale(c)
        val loc = Loc.locale(c)
        val room = widthDp - 2 * 16f
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        fun width(s: String, size: Float, tf: Typeface = Typeface.DEFAULT) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * 10; typeface = tf }.measureText(s) / 10

        // time vs. icon + temperature
        val tempW = 44 + 6 + width(w?.let { "${it.temp}°" } ?: "—", 36 * f, light) + GAP
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")).replace(Regex("\\d"), "0")
        val timeW = width(time, 64 * f, light)
        timeSize = 64 * f * minOf(1f, (room - tempW) / timeW)

        // date vs. "↑7° ↓3°"
        val short = w?.let { "↑${it.max}° ↓${it.min}°" } ?: ""
        val shortW = width(short, 14 * f) + GAP
        val today = LocalDate.now()
        fun dateW(p: String) = width(DateTimeFormatter.ofPattern(p, loc).format(today), 16 * f)
        val pattern = listOf("EEEE, d MMMM", "EEE, d MMMM").firstOrNull { dateW(it) + shortW <= room } ?: "EEE, d MMM"
        val left = maxOf(dateW(pattern), timeW * timeSize / (64 * f))
        val full = if (short.isEmpty()) place else "$short · $place"
        hilo = if (left + GAP + width(full, 14 * f) <= room) full else short

        // TextClock follows the phone's language; when the app is set to another one, write the date ourselves
        val sameLang = loc.language == Resources.getSystem().configuration.locales[0].language
        dateFormat = if (sameLang) pattern
        else "'" + DateTimeFormatter.ofPattern(pattern, loc).format(today).replace("'", "''") + "'"
    }

    private companion object { const val GAP = 10f }
}

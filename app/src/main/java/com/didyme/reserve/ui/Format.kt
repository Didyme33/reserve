package com.didyme.reserve.ui

import com.didyme.reserve.L
import com.didyme.reserve.Lang
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/** Tailles et dates dans la langue de l'interface (« 2,59 Go », « 670 MB », « hier, 18:42 »). */
object Format {
    fun size(bytes: Long): String {
        val b = bytes.toDouble()
        val sep = if (Lang.french) "," else "."
        val go = L("Go", "GB"); val mo = L("Mo", "MB")
        return when {
            b >= 1e9 -> "%.2f $go".format(Lang.locale, b / 1e9).replace("${sep}00 ", " ").replace(Regex("\\$sep(\\d)0 "), "$sep$1 ")
            b >= 1e7 -> "${Math.round(b / 1e6)} $mo"
            b >= 1e6 -> "%.1f $mo".format(Lang.locale, b / 1e6).replace("${sep}0 ", " ")
            b >= 1e3 -> "${Math.round(b / 1e3)} ${L("Ko", "kB")}"
            else -> "$bytes ${L("o", "B")}"
        }
    }

    /** Durée restante approximative : « 28 s », « 4 min », « 1 h 10 ». */
    fun eta(seconds: Long): String = when {
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${(seconds + 30) / 60} min"
        else -> "${seconds / 3600} h ${"%02d".format((seconds % 3600) / 60)}"
    }

    fun whenUsed(ms: Long, now: Long = System.currentTimeMillis()): String {
        val day = { t: Long -> Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 400 + it.get(Calendar.DAY_OF_YEAR) } }
        val time = SimpleDateFormat("HH:mm", Lang.locale).format(Date(ms))
        return when (day(now) - day(ms)) {
            0 -> L("aujourd'hui, $time", "today, $time")
            1 -> L("hier, $time", "yesterday, $time")
            else -> SimpleDateFormat(L("d MMMM", "MMMM d"), Lang.locale).format(Date(ms))
        }
    }

    fun date(ms: Long): String = SimpleDateFormat(L("dd/MM/yyyy", "MMM d, yyyy"), Lang.locale).format(Date(ms))
}

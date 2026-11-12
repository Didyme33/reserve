package com.didyme.reserve.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Tailles et dates à la française (« 2,59 Go », « 670 Mo », « hier, 18:42 »). Kotlin pur. */
object Format {
    fun size(bytes: Long): String {
        val b = bytes.toDouble()
        return when {
            b >= 1e9 -> "%.2f Go".format(Locale.FRANCE, b / 1e9).replace(",00 ", " ").replace(Regex(",(\\d)0 "), ",$1 ")
            b >= 1e7 -> "${Math.round(b / 1e6)} Mo"
            b >= 1e6 -> "%.1f Mo".format(Locale.FRANCE, b / 1e6).replace(",0 ", " ")
            b >= 1e3 -> "${Math.round(b / 1e3)} Ko"
            else -> "$bytes o"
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
        val time = SimpleDateFormat("HH:mm", Locale.FRANCE).format(Date(ms))
        return when (day(now) - day(ms)) {
            0 -> "aujourd'hui, $time"
            1 -> "hier, $time"
            else -> SimpleDateFormat("d MMMM", Locale.FRANCE).format(Date(ms))
        }
    }

    fun date(ms: Long): String = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).format(Date(ms))
}

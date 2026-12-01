package bw.ridingapp.rider.util

import java.util.Locale
import kotlin.math.roundToInt

object Format {
    /** 3500 thebe -> "P35.00"; other currencies show their code */
    fun money(minor: Int, currency: String = "BWP"): String {
        val amount = String.format(Locale.US, "%,.2f", minor / 100.0)
        return if (currency == "BWP") "P$amount" else "$currency $amount"
    }

    /** 850 -> "850 m", 3750 -> "3.8 km" */
    fun distance(meters: Int): String =
        if (meters < 1000) "${(meters / 10.0).roundToInt() * 10} m"
        else String.format(Locale.US, "%.1f km", meters / 1000.0)

    /** 420 -> "7 min", 4000 -> "1 h 7 min" */
    fun duration(seconds: Int): String {
        val minutes = maxOf(1, (seconds / 60.0).roundToInt())
        return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
    }

    fun rating(r: Double?): String = r?.let { String.format(Locale.US, "%.1f", it) } ?: "New"

    /** "71234567" -> "+267 71 234 567" for display; anything else is returned unchanged */
    fun phone(e164: String): String {
        val m = Regex("^\\+267(\\d{2})(\\d{3})(\\d{3})$").find(e164) ?: return e164
        val (a, b, c) = m.destructured
        return "+267 $a $b $c"
    }

    fun vehicle(make: String?, model: String?, color: String?): String =
        listOfNotNull(color, make, model).joinToString(" ")
}

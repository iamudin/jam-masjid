package id.jammasjid.tv

import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Perhitungan jadwal sholat secara lokal (tanpa internet).
 * Default memakai kriteria Kemenag RI: Subuh 20°, Isya 18°, Ashar Syafi'i, ihtiyat 2 menit.
 * Hasil berupa menit sejak pukul 00:00 waktu lokal (zona dari pengaturan).
 */
object PrayerCalc {

    val ORDER = listOf("imsak", "subuh", "syuruq", "dhuha", "dzuhur", "ashar", "maghrib", "isya")

    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun dsin(d: Double) = sin(rad(d))
    private fun dcos(d: Double) = cos(rad(d))
    private fun dtan(d: Double) = tan(rad(d))
    private fun darcsin(x: Double) = deg(asin(x))
    private fun darccos(x: Double) = deg(acos(x))
    private fun darctan2(y: Double, x: Double) = deg(atan2(y, x))
    private fun darccot(x: Double) = deg(atan(1.0 / x))
    private fun fixAngle(a: Double) = a - 360.0 * floor(a / 360.0)
    private fun fixHour(a: Double) = a - 24.0 * floor(a / 24.0)

    private fun julian(year: Int, month: Int, day: Int): Double {
        var y = year; var m = month
        if (m <= 2) { y -= 1; m += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + b - 1524.5
    }

    private class Sun(val decl: Double, val eqt: Double)

    private fun sunPosition(jd: Double): Sun {
        val d = jd - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g))
        val e = 23.439 - 0.00000036 * d
        val ra = fixHour(darctan2(dcos(e) * dsin(l), dcos(l)) / 15.0)
        val eqt = q / 15.0 - ra
        val decl = darcsin(dsin(e) * dsin(l))
        return Sun(decl, eqt)
    }

    /** @return peta kunci -> menit sejak tengah malam, urut sesuai [ORDER]. */
    fun compute(date: LocalDate, s: JSONObject): LinkedHashMap<String, Int> {
        val lat = s.optDouble("latitude", -6.2)
        val lng = s.optDouble("longitude", 106.8166)
        val tz = s.optDouble("timezone", 7.0)
        val fajrAngle = s.optDouble("fajrAngle", 20.0)
        val ishaAngle = s.optDouble("ishaAngle", 18.0)
        val dhuhaAngle = s.optDouble("dhuhaAngle", 4.5)
        val asrFactor = s.optDouble("asrFactor", 1.0)
        val ihtiyat = s.optInt("ihtiyat", 2)

        val jd = julian(date.year, date.monthValue, date.dayOfMonth) - lng / (15.0 * 24.0)

        fun midDay(t: Double) = fixHour(12.0 - sunPosition(jd + t).eqt)

        // angle = sudut depresi matahari di bawah ufuk (negatif = di atas ufuk)
        fun angleTime(angle: Double, t: Double, ccw: Boolean): Double {
            val decl = sunPosition(jd + t).decl
            val noon = midDay(t)
            val c = (-dsin(angle) - dsin(decl) * dsin(lat)) / (dcos(decl) * dcos(lat))
            val h = darccos(c.coerceIn(-1.0, 1.0)) / 15.0
            return noon + if (ccw) -h else h
        }

        fun asrTime(factor: Double, t: Double): Double {
            val decl = sunPosition(jd + t).decl
            val angle = -darccot(factor + dtan(abs(lat - decl)))
            return angleTime(angle, t, false)
        }

        val adjust = tz - lng / 15.0
        val fajr = angleTime(fajrAngle, 5.0 / 24, true) + adjust
        val sunrise = angleTime(0.833, 6.0 / 24, true) + adjust
        val dhuha = angleTime(-dhuhaAngle, 7.0 / 24, true) + adjust
        val dhuhr = midDay(12.0 / 24) + adjust
        val asr = asrTime(asrFactor, 13.0 / 24) + adjust
        val sunset = angleTime(0.833, 18.0 / 24, false) + adjust
        val isha = angleTime(ishaAngle, 18.0 / 24, false) + adjust

        fun up(h: Double) = ceil(h * 60.0 - 1e-6).toInt() + ihtiyat
        fun adj(k: String) = s.optInt("adj_$k", 0)

        val subuh = up(fajr) + adj("subuh")
        val out = LinkedHashMap<String, Int>()
        out["imsak"] = subuh - s.optInt("imsakMinutes", 10)
        out["subuh"] = subuh
        out["syuruq"] = floor(sunrise * 60.0).toInt() - ihtiyat + adj("syuruq")
        out["dhuha"] = up(dhuha) + adj("dhuha")
        out["dzuhur"] = up(dhuhr) + adj("dzuhur")
        out["ashar"] = up(asr) + adj("ashar")
        out["maghrib"] = up(sunset) + adj("maghrib")
        out["isya"] = up(isha) + adj("isya")
        return out
    }
}

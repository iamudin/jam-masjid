package id.jammasjid.tv

import android.icu.util.IslamicCalendar
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Menyusun "state" lengkap yang dikirim ke template setiap detik:
 * jam, tanggal Masehi & Hijriah, jadwal, sholat berikutnya, fase (adzan/iqamah/sholat), media, teks berjalan.
 */
class Scheduler(private val store: Store) {

    @Volatile var testStartMs: Long = 0L

    private var cacheKey = ""
    private var cacheToday: Map<String, Int> = emptyMap()
    private var cacheTomorrow: Map<String, Int> = emptyMap()

    companion object {
        val NAMES = mapOf(
            "imsak" to "Imsak", "subuh" to "Subuh", "syuruq" to "Syuruq", "dhuha" to "Dhuha",
            "dzuhur" to "Dzuhur", "ashar" to "Ashar", "maghrib" to "Maghrib", "isya" to "Isya"
        )
        val WAJIB = listOf("subuh", "dzuhur", "ashar", "maghrib", "isya")
        val HIJRI_MONTHS = listOf(
            "Muharram", "Safar", "Rabiul Awal", "Rabiul Akhir", "Jumadil Awal", "Jumadil Akhir",
            "Rajab", "Sya'ban", "Ramadhan", "Syawal", "Dzulqa'dah", "Dzulhijjah"
        )
        private val LOCALE_ID = Locale("id", "ID")
        private val FMT_DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", LOCALE_ID)
        private val FMT_CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")
        private const val TEST_ADZAN = 15_000L
        private const val TEST_IQAMAH = 30_000L
        private const val TEST_SHOLAT = 30_000L
    }

    fun nowMs(): Long = System.currentTimeMillis() + store.settings.optLong("timeOffsetMs", 0L)

    private fun hm(min: Int): String {
        val m = ((min % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    @Synchronized
    fun buildState(): JSONObject {
        val s = store.settings
        val tzHours = s.optDouble("timezone", 7.0)
        val offset = ZoneOffset.ofTotalSeconds((tzHours * 3600).toInt().coerceIn(-18 * 3600, 18 * 3600))
        val now = nowMs()
        val local = Instant.ofEpochMilli(now).atOffset(offset)
        val today = local.toLocalDate()

        val key = "$today|${store.version}"
        if (key != cacheKey) {
            cacheToday = PrayerCalc.compute(today, s)
            cacheTomorrow = PrayerCalc.compute(today.plusDays(1), s)
            cacheKey = key
        }

        fun epochOf(date: LocalDate, minutes: Int): Long =
            date.atStartOfDay().toInstant(offset).toEpochMilli() + minutes * 60_000L

        val isFriday = today.dayOfWeek == DayOfWeek.FRIDAY
        fun nameOf(k: String, friday: Boolean) = if (k == "dzuhur" && friday) "Jumat" else NAMES[k] ?: k

        // ---- jadwal hari ini
        val prayers = JSONArray()
        for (k in PrayerCalc.ORDER) {
            val m = cacheToday[k] ?: continue
            prayers.put(JSONObject().apply {
                put("key", k)
                put("name", nameOf(k, isFriday))
                put("time", hm(m))
                put("epoch", epochOf(today, m))
                put("wajib", k in WAJIB)
            })
        }

        // ---- sholat wajib berikutnya
        var next: JSONObject? = null
        for (k in WAJIB) {
            val e = epochOf(today, cacheToday[k] ?: continue)
            if (e > now) { next = obj(k, nameOf(k, isFriday), hm(cacheToday[k]!!), e, now); break }
        }
        if (next == null) {
            val tomorrow = today.plusDays(1)
            val m = cacheTomorrow["subuh"] ?: 0
            next = obj("subuh", "Subuh", hm(m), epochOf(tomorrow, m), now)
        }

        // ---- fase adzan / iqamah / sholat
        val phase = JSONObject().put("mode", "normal")
        val adzanMs = s.optInt("adzanMinutes", 4) * 60_000L
        val test = testStartMs
        if (test > 0 && System.currentTimeMillis() - test < TEST_ADZAN + TEST_IQAMAH + TEST_SHOLAT) {
            val el = System.currentTimeMillis() - test
            fillPhase(phase, el, TEST_ADZAN, TEST_IQAMAH, TEST_SHOLAT, "test", "Tes", false)
        } else {
            for (k in WAJIB) {
                val t0 = epochOf(today, cacheToday[k] ?: continue)
                val friday = isFriday && k == "dzuhur"
                val iq = if (friday) 0L else s.optInt("iqamah_$k", 10) * 60_000L
                val sh = (if (friday) s.optInt("jumatMinutes", 45) else s.optInt("sholatMinutes", 10)) * 60_000L
                val el = now - t0
                if (el >= 0 && el < adzanMs + iq + sh) {
                    fillPhase(phase, el, adzanMs, iq, sh, k, nameOf(k, friday), friday)
                    break
                }
            }
        }

        // ---- tanggal
        val maghribEpoch = epochOf(today, cacheToday["maghrib"] ?: 1080)
        var hijriDate = today.plusDays(s.optInt("hijriAdjust", 0).toLong())
        if (s.optBoolean("hijriAfterMaghrib", true) && now >= maghribEpoch) hijriDate = hijriDate.plusDays(1)
        val hijri = hijriString(hijriDate)

        // ---- media
        val media = JSONArray()
        val list = store.media
        for (i in 0 until list.length()) {
            val m = list.getJSONObject(i)
            if (!m.optBoolean("enabled", true)) continue
            media.put(JSONObject().apply {
                put("id", m.optString("id"))
                put("url", "/media/" + m.optString("file"))
                put("type", m.optString("type"))
                put("name", m.optString("name"))
                put("durationSec", m.optInt("durationSec", 0))
            })
        }

        return JSONObject().apply {
            put("api", 1)
            put("version", store.version)
            put("now", now)
            put("tzOffsetMinutes", (tzHours * 60).toInt())
            put("clock", local.format(FMT_CLOCK))
            put("date", JSONObject().apply {
                put("masehi", local.format(FMT_DATE))
                put("hijri", hijri)
                put("dayOfWeek", today.dayOfWeek.value)
                put("isFriday", isFriday)
            })
            put("masjid", JSONObject().apply {
                put("name", s.optString("masjidName"))
                put("address", s.optString("address"))
                val logo = s.optString("logoFile")
                put("logo", if (logo.isNotEmpty()) "/logo/$logo" else "")
            })
            val texts = s.optJSONArray("runningTexts") ?: JSONArray()
            put("runningTexts", texts)
            // gabungan 1 baris, untuk template lama yang masih memakai runningText
            put("runningText", (0 until texts.length()).joinToString("   •   ") { texts.optString(it) })
            put("prayers", prayers)
            put("next", next)
            put("phase", phase)
            put("media", media)
            put("settings", JSONObject().apply {
                put("slideDurationSec", s.optInt("slideDurationSec", 10))
                put("videoSound", s.optBoolean("videoSound", false))
            })
        }
    }

    private fun obj(k: String, name: String, time: String, epoch: Long, now: Long) = JSONObject().apply {
        put("key", k); put("name", name); put("time", time); put("epoch", epoch)
        put("remainingSec", ((epoch - now) / 1000).coerceAtLeast(0))
    }

    private fun fillPhase(p: JSONObject, el: Long, adzan: Long, iq: Long, sh: Long, key: String, name: String, friday: Boolean) {
        val (mode, remain) = when {
            el < adzan -> "adzan" to (adzan - el)
            el < adzan + iq -> "iqamah" to (adzan + iq - el)
            else -> "sholat" to (adzan + iq + sh - el)
        }
        p.put("mode", mode)
        p.put("prayerKey", key)
        p.put("prayerName", name)
        p.put("isJumat", friday)
        p.put("remainingSec", (remain + 999) / 1000)
    }

    private fun hijriString(date: LocalDate): String {
        return try {
            val cal = IslamicCalendar(android.icu.util.TimeZone.getTimeZone("UTC"))
            cal.calculationType = IslamicCalendar.CalculationType.ISLAMIC_UMALQURA
            cal.timeInMillis = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            val d = cal.get(IslamicCalendar.DAY_OF_MONTH)
            val m = cal.get(IslamicCalendar.MONTH)
            val y = cal.get(IslamicCalendar.YEAR)
            "$d ${HIJRI_MONTHS.getOrElse(m) { "" }} $y H"
        } catch (e: Exception) { "" }
    }
}

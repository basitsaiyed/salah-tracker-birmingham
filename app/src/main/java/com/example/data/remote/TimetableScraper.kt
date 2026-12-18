package com.example.data.remote

import com.example.data.local.DailyTimetableEntity
import com.example.domain.model.PrayerType
import com.example.util.PrayerTimeUtils
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

@JsonClass(generateAdapter = true)
data class Masjid247MonthlyResponse(
    val masjidId: Int? = null,
    val name: String? = null,
    val year: Int? = null,
    val month: Int? = null,
    val days: List<Masjid247DayDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class Masjid247DayDto(
    val date: String = "",
    val hijriDate: Masjid247HijriDto? = null,
    val begFajr: String = "",
    val jamFajr: String = "",
    val sunrise: String = "",
    val begDhuhr: String = "",
    val jamDhuhr: String = "",
    val begAsar: String = "",
    val jamAsar: String = "",
    val begMaghrib: String = "",
    val jamMaghrib: String = "",
    val begEsha: String = "",
    val jamEsha: String = ""
)

@JsonClass(generateAdapter = true)
data class Masjid247HijriDto(
    val formattedDate: String = ""
)

class TimetableScraper(
    private val okHttpClient: OkHttpClient,
    private val alAdhanApi: AlAdhanApi,
    private val moshi: Moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
) {

    private val masjid247Adapter = moshi.adapter(Masjid247MonthlyResponse::class.java)

    private val scrapeClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Tier 1: Birmingham Central Mosque official website (centralmosque.org.uk).
     * Checks the monthly timetable table first (so both today and tomorrow match the official month),
     * then falls back to the homepage prayer cards for today.
     */
    suspend fun fetchFromBirminghamCentralMosque(dateIso: String, todayIso: String): DailyTimetableEntity? =
        withTimeoutOrNull(10_000L) {
            withContext(Dispatchers.IO) {
                val failedHosts = mutableSetOf<String>()
                val urls = listOf(
                    "https://centralmosque.org.uk/timetable/",
                    "https://centralmosque.org.uk/",
                    "https://centralmosque.org.uk/monthly-timetable/",
                    "https://centralmosque.org.uk/prayer-times/"
                )
                val isToday = (dateIso == todayIso)
                for (url in urls) {
                    val html = fetchHtml(url, failedHosts) ?: continue
                    val parsed = parseMosqueHtml(html, dateIso, isTargetToday = isToday)
                    if (parsed != null) {
                        return@withContext enrichHijriIfNeeded(parsed, dateIso, "Birmingham Central Mosque")
                    }
                }
                null
            }
        }

    /**
     * Tier 2: Secondary websites carrying Birmingham Central Mosque & Birmingham timetables,
     * prioritizing Masjid 24/7 (Birmingham Central Mosque, masjidId 155) first.
     */
    suspend fun fetchFromSecondaryWebsite(dateIso: String, todayIso: String): DailyTimetableEntity? =
        withTimeoutOrNull(14_000L) {
            withContext(Dispatchers.IO) {
                val failedHosts = mutableSetOf<String>()

                // 2a. Masjid 24/7 direct monthly JSON feed for Birmingham Central Mosque (ID 155)
                val masjid247Result = fetchFromMasjid247Api(dateIso, failedHosts)
                if (masjid247Result != null) {
                    val withSunrise = fillMissingSunriseIfNeeded(masjid247Result, dateIso, failedHosts)
                    return@withContext enrichHijriIfNeeded(withSunrise, dateIso, "Masjid 24/7 (Birmingham Central)")
                }

                val isToday = (dateIso == todayIso)

                // 2b. Masjid 24/7 HTML fallback URLs (in case an HTML mirror is served)
                val masjid247HtmlUrls = listOf(
                    "https://www.masjid247.com/prayertimes/gbr/birmingham/birmingham-central-mosque/monthly/155",
                    "https://www.masjid247.com/masjid/birmingham-central-mosque"
                )
                for (url in masjid247HtmlUrls) {
                    val html = fetchHtml(url, failedHosts) ?: continue
                    val parsed = parseSecondarySiteHtml(
                        html = html,
                        dateIso = dateIso,
                        isTargetToday = isToday,
                        sourceLabel = "Masjid 24/7 (Birmingham Central)"
                    )
                    if (parsed != null) {
                        return@withContext enrichHijriIfNeeded(parsed, dateIso, "Masjid 24/7 (Birmingham Central)")
                    }
                }

                // 2c. Other secondary Birmingham Central Mosque / Birmingham timetable mirrors
                val secondaryMirrors = listOf(
                    "https://thepillarsapp.com/mosques/uk/birmingham/birmingham-central-mosque/" to "Pillars (Birmingham Central)",
                    "https://thepillarsapp.com/prayer-times/uk/birmingham/" to "Pillars (Birmingham)",
                    "https://masjidbox.com/prayer-times/birmingham-mosque-trust" to "MasjidBox (Birmingham Central)",
                    "https://masjidbox.com/prayer-times/birmingham-central-mosque" to "MasjidBox (Birmingham Central)",
                    "https://www.salahtimes.com/uk/birmingham" to "SalahTimes Birmingham",
                    "https://www.islamicfinder.org/world/united-kingdom/2655603/birmingham-prayer-times/" to "IslamicFinder Birmingham"
                )
                for ((url, label) in secondaryMirrors) {
                    val html = fetchHtml(url, failedHosts) ?: continue
                    val parsed = parseSecondarySiteHtml(
                        html = html,
                        dateIso = dateIso,
                        isTargetToday = isToday,
                        sourceLabel = label
                    )
                    if (parsed != null) {
                        return@withContext enrichHijriIfNeeded(parsed, dateIso, label)
                    }
                }

                null
            }
        }

    /**
     * Fetches the official Birmingham Central Mosque monthly JSON blob from Masjid 24/7 CDN (masjidId = 155).
     */
    private fun fetchFromMasjid247Api(
        dateIso: String,
        failedHosts: MutableSet<String> = mutableSetOf()
    ): DailyTimetableEntity? {
        val parts = dateIso.split("-")
        val year = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val month = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val urls = listOf(
            "https://cdn.masjid247.com/jsonfiles/timetables/155/$year/$month.json.gz",
            "https://cdn.masjid247.com/jsonfiles/timetables/155/$year/${String.format(Locale.US, "%02d", month)}.json.gz"
        )
        for (url in urls) {
            val bytes = fetchBytes(url, failedHosts) ?: continue
            val jsonText = decodePossiblyGzippedUtf8(bytes) ?: continue
            val parsed = parseMasjid247Json(jsonText, dateIso)
            if (parsed != null) return parsed
        }
        return null
    }

    internal fun parseMasjid247Json(jsonText: String, dateIso: String): DailyTimetableEntity? {
        val parts = dateIso.split("-")
        val targetYear = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val targetMonth = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val targetDay = parts.getOrNull(2)?.toIntOrNull() ?: return null

        val cleanJson = jsonText.trimStart('\uFEFF').trim()
        val response = runCatching { masjid247Adapter.fromJson(cleanJson) }.getOrNull() ?: return null

        if (response.year != null && response.year != targetYear) return null
        if (response.month != null && response.month != targetMonth) return null

        val dayDto = response.days.firstOrNull { it.date.trim().toIntOrNull() == targetDay } ?: return null

        val fajrS = PrayerTimeUtils.normalizeMosqueTime(dayDto.begFajr, PrayerType.FAJR) ?: return null
        val fajrJ = PrayerTimeUtils.normalizeMosqueTime(dayDto.jamFajr, PrayerType.FAJR)
            ?: PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR)
        val sunrise = dayDto.sunrise.takeIf { it.isNotBlank() }
            ?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) } ?: ""
        val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(dayDto.begDhuhr, PrayerType.DHUHR) ?: return null
        val dhuhrJ = PrayerTimeUtils.normalizeMosqueTime(dayDto.jamDhuhr, PrayerType.DHUHR)
            ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR)
        val asrS = PrayerTimeUtils.normalizeMosqueTime(dayDto.begAsar, PrayerType.ASR) ?: return null
        val asrJ = PrayerTimeUtils.normalizeMosqueTime(dayDto.jamAsar, PrayerType.ASR)
            ?: PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR)
        val maghribS = PrayerTimeUtils.normalizeMosqueTime(dayDto.begMaghrib, PrayerType.MAGHRIB) ?: return null
        val maghribJ = PrayerTimeUtils.normalizeMosqueTime(dayDto.jamMaghrib, PrayerType.MAGHRIB)
            ?: PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB)
        val ishaS = PrayerTimeUtils.normalizeMosqueTime(dayDto.begEsha, PrayerType.ISHA) ?: return null
        val ishaJ = PrayerTimeUtils.normalizeMosqueTime(dayDto.jamEsha, PrayerType.ISHA)
            ?: PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA)

        val rawHijri = dayDto.hijriDate?.formattedDate.orEmpty().trim()
        val hijri = if (rawHijri.isNotBlank() && !rawHijri.endsWith("AH", ignoreCase = true)) {
            "$rawHijri AH"
        } else {
            rawHijri
        }

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrS, fajrJamaat = fajrJ,
            sunrise = sunrise,
            dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
            asrStart = asrS, asrJamaat = asrJ,
            maghribStart = maghribS, maghribJamaat = maghribJ,
            ishaStart = ishaS, ishaJamaat = ishaJ,
            hijriDate = hijri,
            sourceLabel = "Masjid 24/7 (Birmingham Central)",
            fetchedAtMillis = System.currentTimeMillis()
        )
    }

    private suspend fun fillMissingSunriseIfNeeded(
        entity: DailyTimetableEntity,
        dateIso: String,
        failedHosts: MutableSet<String>
    ): DailyTimetableEntity {
        if (entity.sunrise.isNotBlank()) return entity

        val resolvedSunrise = withTimeoutOrNull(3_000L) {
            val pillarsHtml = fetchHtml("https://thepillarsapp.com/prayer-times/uk/birmingham/", failedHosts)
            pillarsHtml
                ?.let { parsePillarsCityScheduleJson(it, dateIso, "Pillars (Birmingham)") }
                ?.sunrise
                ?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    val resp = alAdhanApi.getTimingsByCoordinates(PrayerTimeUtils.isoToDdMmYyyy(dateIso))
                    cleanApiTime(resp.data?.timings?.Sunrise.orEmpty())
                }.getOrNull()
        } ?: PrayerTimeUtils.minutesToTime24(
            (PrayerTimeUtils.parseMinutesOfDay(entity.fajrStart) ?: 360) + 89
        )

        return entity.copy(sunrise = resolvedSunrise)
    }

    /**
     * Tier 4: AlAdhan API for Birmingham Central Mosque coordinates (52.4735, -1.8944).
     */
    suspend fun fetchFromAlAdhan(dateIso: String): DailyTimetableEntity? =
        withTimeoutOrNull(8_000L) {
            withContext(Dispatchers.IO) {
                val ddMmYyyy = PrayerTimeUtils.isoToDdMmYyyy(dateIso)
                val response = runCatching {
                    alAdhanApi.getTimingsByCoordinates(ddMmYyyy)
                }.getOrNull()?.takeIf { it.code == 200 && it.data?.timings != null }
                    ?: runCatching {
                        alAdhanApi.getTimingsByCity(ddMmYyyy)
                    }.getOrNull()?.takeIf { it.code == 200 && it.data?.timings != null }
                    ?: return@withContext null

                val timings = response.data!!.timings!!
                val fajr = cleanApiTime(timings.Fajr) ?: return@withContext null
                val sunrise = cleanApiTime(timings.Sunrise) ?: return@withContext null
                val dhuhr = cleanApiTime(timings.Dhuhr) ?: return@withContext null
                val asr = cleanApiTime(timings.Asr) ?: return@withContext null
                val maghrib = cleanApiTime(timings.Maghrib) ?: return@withContext null
                val isha = cleanApiTime(timings.Isha) ?: return@withContext null

                val hijri = formatAlAdhanHijri(response.data.date?.hijri)
                    .ifBlank { PrayerTimeUtils.computeLocalHijriDate(dateIso) }

                DailyTimetableEntity(
                    dateIso = dateIso,
                    fajrStart = fajr,
                    fajrJamaat = PrayerTimeUtils.defaultJamaatFromStart(fajr, PrayerType.FAJR),
                    sunrise = sunrise,
                    dhuhrStart = dhuhr,
                    dhuhrJamaat = PrayerTimeUtils.defaultJamaatFromStart(dhuhr, PrayerType.DHUHR),
                    asrStart = asr,
                    asrJamaat = PrayerTimeUtils.defaultJamaatFromStart(asr, PrayerType.ASR),
                    maghribStart = maghrib,
                    maghribJamaat = PrayerTimeUtils.defaultJamaatFromStart(maghrib, PrayerType.MAGHRIB),
                    ishaStart = isha,
                    ishaJamaat = PrayerTimeUtils.defaultJamaatFromStart(isha, PrayerType.ISHA),
                    hijriDate = hijri,
                    sourceLabel = "AlAdhan API (Birmingham)",
                    fetchedAtMillis = System.currentTimeMillis()
                )
            }
        }

    private suspend fun enrichHijriIfNeeded(
        entity: DailyTimetableEntity,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity {
        val hijri = entity.hijriDate.ifBlank {
            withTimeoutOrNull(2_500L) {
                runCatching {
                    val resp = alAdhanApi.getTimingsByCoordinates(PrayerTimeUtils.isoToDdMmYyyy(dateIso))
                    formatAlAdhanHijri(resp.data?.date?.hijri)
                }.getOrNull()
            }.orEmpty().ifBlank { PrayerTimeUtils.computeLocalHijriDate(dateIso) }
        }
        return entity.copy(hijriDate = hijri, sourceLabel = sourceLabel)
    }

    private fun extractHost(url: String): String? =
        runCatching { URI(url).host?.lowercase(Locale.US) }.getOrNull()

    private fun fetchHtml(url: String, failedHosts: MutableSet<String> = mutableSetOf()): String? {
        val host = extractHost(url)
        if (host != null && failedHosts.contains(host)) return null
        return try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
                )
                .build()
            scrapeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (_: IOException) {
            if (host != null) failedHosts.add(host)
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchBytes(url: String, failedHosts: MutableSet<String> = mutableSetOf()): ByteArray? {
        val host = extractHost(url)
        if (host != null && failedHosts.contains(host)) return null
        return try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
                )
                .build()
            scrapeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.bytes()
            }
        } catch (_: IOException) {
            if (host != null) failedHosts.add(host)
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodePossiblyGzippedUtf8(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val isGzip = bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0x1F &&
                (bytes[1].toInt() and 0xFF) == 0x8B
            if (isGzip) {
                GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                String(bytes, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    internal fun findBirminghamCentralLink(html: String, baseUrl: String): String? {
        val anchorRegex = Regex(
            """<a\s+[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (match in anchorRegex.findAll(html)) {
            val href = match.groupValues[1].trim()
            val text = stripTags(match.groupValues[2]).lowercase(Locale.UK)
            val hrefLower = href.lowercase(Locale.UK)
            val isBirminghamCentral =
                text.contains("birmingham central") ||
                    hrefLower.contains("birmingham-central") ||
                    text.contains("birmingham mosque trust")
            if (isBirminghamCentral) {
                return when {
                    href.startsWith("http", ignoreCase = true) -> href
                    href.startsWith("/") -> "$baseUrl$href"
                    else -> "$baseUrl/$href"
                }
            }
        }
        return null
    }

    internal fun parseMosqueHtml(
        html: String,
        dateIso: String,
        isTargetToday: Boolean
    ): DailyTimetableEntity? = parseSecondarySiteHtml(
        html = html,
        dateIso = dateIso,
        isTargetToday = isTargetToday,
        sourceLabel = "Birmingham Central Mosque"
    )

    internal fun parseSecondarySiteHtml(
        html: String,
        dateIso: String,
        isTargetToday: Boolean,
        sourceLabel: String
    ): DailyTimetableEntity? {
        // 1. Dedicated Central Mosque prayer-time card blocks (<h3 class="mptt-sec-title">...<div class="prayer-start">)
        if (isTargetToday) {
            val cardMatch = parseCentralMosqueCards(html, dateIso, sourceLabel)
            if (cardMatch != null) return cardMatch
        }

        // 2. Monthly/daily HTML <table> row matching day AND month/year (handles Zawal 12-col & standard 11-col)
        val tableMatch = parseMonthlyTableFromHtml(html, dateIso, sourceLabel)
        if (tableMatch != null) return tableMatch

        // 3. Pillars city date-map JSON ("yyyy-MM-dd": "06:42 08:11 12:07 - 14:07 15:53 17:33")
        val pillarsCityMatch = parsePillarsCityScheduleJson(html, dateIso, sourceLabel)
        if (pillarsCityMatch != null) return pillarsCityMatch

        // 4. Structured Pillars mosque "Fajr, athan HH:mm, iqama HH:mm" accessible strings (for today)
        if (isTargetToday) {
            val pillarsAthanIqama = parsePillarsAthanIqamaLabels(html, dateIso, sourceLabel)
            if (pillarsAthanIqama != null) return pillarsAthanIqama

            // 5. Embedded JSON schedule payloads
            val jsonMatch = parseEmbeddedJsonTimings(html, dateIso, sourceLabel)
            if (jsonMatch != null) return jsonMatch

            // 6. Prayer label blocks in visible HTML text (excluding "Next jamaat is ..." summary banners)
            val cleaned = stripTagsToLines(html)
                .lines()
                .filterNot { it.contains("next jamaat is", ignoreCase = true) }
                .joinToString("\n")
            return parseByPrayerLabels(cleaned, dateIso, sourceLabel)
        }

        return null
    }

    internal fun parseGenericTimetableHtml(
        html: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        val cleaned = stripTagsToLines(html)
        return parseByPrayerLabels(cleaned, dateIso, sourceLabel)
    }

    internal fun parseCentralMosqueCards(
        html: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        if (!html.contains("prayer-start", ignoreCase = true)) return null

        val blockRegex = Regex(
            """<div[^>]*class=["'][^"']*prayer-time[^"']*["'][^>]*>(.*?)</div>\s*(?=<div[^>]*class=["'][^"']*prayer-time|</div>)""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        // Fallback: match each <h3 ...>Label</h3> followed closely by prayer-start / optional prayer-jamaat
        val itemRegex = Regex(
            """<h3[^>]*>(.*?)</h3>.*?<div[^>]*class=["'][^"']*prayer-start[^"']*["'][^>]*>(.*?)</div>(?:\s*<div[^>]*class=["'][^"']*prayer-jamaat[^"']*["'][^>]*>(.*?)</div>)?""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )

        val map = mutableMapOf<String, Pair<String, String?>>()
        val matches = itemRegex.findAll(html).toList()
        if (matches.isEmpty()) {
            // Try simpler block scan if tags vary slightly
            for (b in blockRegex.findAll(html)) {
                val block = b.groupValues[1]
                val title = Regex("""<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(block)?.groupValues?.getOrNull(1)?.let(::stripTags)?.trim()?.lowercase(Locale.UK) ?: continue
                val start = Regex("""prayer-start[^>]*>(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(block)?.groupValues?.getOrNull(1)?.let(::stripTags)?.let(::extractTimeToken) ?: continue
                val jamaat = Regex("""prayer-jamaat[^>]*>(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(block)?.groupValues?.getOrNull(1)?.let(::stripTags)?.let(::extractTimeToken)
                map[title] = start to jamaat
            }
        } else {
            for (m in matches) {
                val title = stripTags(m.groupValues[1]).trim().lowercase(Locale.UK)
                val start = extractTimeToken(stripTags(m.groupValues[2])) ?: continue
                val jamaat = m.groupValues.getOrNull(3)?.let(::stripTags)?.let(::extractTimeToken)
                map[title] = start to jamaat
            }
        }

        if (map.isEmpty()) return null

        fun lookup(vararg keys: String): Pair<String, String?>? =
            keys.firstNotNullOfOrNull { k ->
                map.entries.firstOrNull { it.key.contains(k) }?.value
            }

        val fajr = lookup("fajr", "fajar") ?: return null
        val sunrise = lookup("sunrise", "shurooq") ?: return null
        val dhuhr = lookup("zuhr", "dhuhr", "zohr") ?: return null
        val asr = lookup("asr") ?: return null
        val maghrib = lookup("maghrib", "magrib") ?: return null
        val isha = lookup("isha", "esha") ?: return null

        val fajrS = PrayerTimeUtils.normalizeMosqueTime(fajr.first, PrayerType.FAJR) ?: return null
        val sunriseT = PrayerTimeUtils.normalizeMosqueTime(sunrise.first, PrayerType.FAJR) ?: return null
        val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(dhuhr.first, PrayerType.DHUHR) ?: return null
        val asrS = PrayerTimeUtils.normalizeMosqueTime(asr.first, PrayerType.ASR) ?: return null
        val maghribS = PrayerTimeUtils.normalizeMosqueTime(maghrib.first, PrayerType.MAGHRIB) ?: return null
        val ishaS = PrayerTimeUtils.normalizeMosqueTime(isha.first, PrayerType.ISHA) ?: return null

        val fajrJ = fajr.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR)
        val dhuhrJ = dhuhr.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR)
        val asrJ = asr.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR)
        val maghribJ = maghrib.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB)
        val ishaJ = isha.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA)

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrS, fajrJamaat = fajrJ,
            sunrise = sunriseT,
            dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
            asrStart = asrS, asrJamaat = asrJ,
            maghribStart = maghribS, maghribJamaat = maghribJ,
            ishaStart = ishaS, ishaJamaat = ishaJ,
            hijriDate = "",
            sourceLabel = sourceLabel,
            fetchedAtMillis = System.currentTimeMillis()
        )
    }

    internal fun parsePillarsCityScheduleJson(
        html: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        // Matches: "2026-12-14": "06:42 08:11 12:07 - 14:07 15:53 17:33" (Fajr, Sunrise, Dhuhr, Asr1/-, Asr2, Maghrib, Isha)
        val regex = Regex("""["']${Regex.escape(dateIso)}["']\s*:\s*["']([^"']+)["']""")
        val match = regex.find(html) ?: return null
        val tokens = match.groupValues[1].trim().split(Regex("""\s+"""))
        val times = tokens.filter { extractTimeToken(it) != null }
        // Pillars city schedule gives 6 or 7 time tokens (Asr I optional/Hanafi Asr II)
        if (times.size < 6) return null
        val fajrS = PrayerTimeUtils.normalizeMosqueTime(times[0], PrayerType.FAJR) ?: return null
        val sunrise = PrayerTimeUtils.normalizeMosqueTime(times[1], PrayerType.FAJR) ?: return null
        val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(times[2], PrayerType.DHUHR) ?: return null
        val asrS = if (times.size >= 7) {
            PrayerTimeUtils.normalizeMosqueTime(times[4], PrayerType.ASR)
        } else {
            PrayerTimeUtils.normalizeMosqueTime(times[3], PrayerType.ASR)
        } ?: return null
        val maghribS = PrayerTimeUtils.normalizeMosqueTime(times[times.size - 2], PrayerType.MAGHRIB) ?: return null
        val ishaS = PrayerTimeUtils.normalizeMosqueTime(times[times.size - 1], PrayerType.ISHA) ?: return null

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrS, fajrJamaat = PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR),
            sunrise = sunrise,
            dhuhrStart = dhuhrS, dhuhrJamaat = PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR),
            asrStart = asrS, asrJamaat = PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR),
            maghribStart = maghribS, maghribJamaat = PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB),
            ishaStart = ishaS, ishaJamaat = PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA),
            hijriDate = "",
            sourceLabel = sourceLabel,
            fetchedAtMillis = System.currentTimeMillis()
        )
    }

    private fun parsePillarsAthanIqamaLabels(
        html: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        if (!html.contains("athan", ignoreCase = true) || !html.contains("iqama", ignoreCase = true)) {
            return null
        }
        val text = stripTagsToLines(html)
        fun pairFor(vararg names: String): Pair<String, String?>? {
            val alt = names.joinToString("|")
            val r = Regex(
                """(?i)\b(?:$alt)\b,\s*athan\s+(\d{1,2}:\d{2})(?:,\s*iqama\s+(\d{1,2}:\d{2}))?"""
            )
            val m = r.find(text) ?: return null
            return m.groupValues[1] to m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
        }

        val fajr = pairFor("fajr") ?: return null
        val sunrise = pairFor("sunrise") ?: return null
        val dhuhr = pairFor("dhuhr", "zuhr") ?: return null
        val asr = pairFor("asr") ?: return null
        val maghrib = pairFor("maghrib") ?: return null
        val isha = pairFor("isha") ?: return null

        val fajrS = PrayerTimeUtils.normalizeMosqueTime(fajr.first, PrayerType.FAJR) ?: return null
        val sunriseT = PrayerTimeUtils.normalizeMosqueTime(sunrise.first, PrayerType.FAJR) ?: return null
        val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(dhuhr.first, PrayerType.DHUHR) ?: return null
        val asrS = PrayerTimeUtils.normalizeMosqueTime(asr.first, PrayerType.ASR) ?: return null
        val maghribS = PrayerTimeUtils.normalizeMosqueTime(maghrib.first, PrayerType.MAGHRIB) ?: return null
        val ishaS = PrayerTimeUtils.normalizeMosqueTime(isha.first, PrayerType.ISHA) ?: return null

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrS,
            fajrJamaat = fajr.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR),
            sunrise = sunriseT,
            dhuhrStart = dhuhrS,
            dhuhrJamaat = dhuhr.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR),
            asrStart = asrS,
            asrJamaat = asr.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR),
            maghribStart = maghribS,
            maghribJamaat = maghrib.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB),
            ishaStart = ishaS,
            ishaJamaat = isha.second?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA),
            hijriDate = "",
            sourceLabel = sourceLabel,
            fetchedAtMillis = System.currentTimeMillis()
        )
    }

    private fun parseMonthlyTableFromHtml(
        html: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        val dayNum = PrayerTimeUtils.dayOfMonthNumber(dateIso).toIntOrNull() ?: return null
        val parts = dateIso.split("-")
        val targetYear = parts.getOrNull(0)?.toIntOrNull()
        val targetMonth = parts.getOrNull(1)?.toIntOrNull()

        val tableRows = Regex("""<tr[^>]*>(.*?)</tr>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(html)
            .map { rowMatch ->
                Regex("""<t[dh][^>]*>(.*?)</t[dh]>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .findAll(rowMatch.groupValues[1])
                    .map { stripTags(it.groupValues[1]).trim() }
                    .toList()
            }
            .toList()

        val hasZawalColumn = tableRows.any { row ->
            row.any { cell -> cell.contains("zawal", ignoreCase = true) }
        }

        for (cells in tableRows) {
            if (cells.size < 10) continue
            val dateCell = cells.firstOrNull()?.trim().orEmpty()
            val rowDay = extractDayNumberFromDateCell(dateCell) ?: continue
            if (rowDay != dayNum) continue

            // If the date cell specifies a month/year (e.g. "14th December 2026"), verify it matches dateIso
            if (!cellMatchesTargetMonthYear(dateCell, targetMonth, targetYear)) continue

            val times = cells.drop(1).mapNotNull { extractTimeToken(it) }
            if (times.size >= 12 || (hasZawalColumn && times.size >= 12)) {
                // Birmingham Central Mosque monthly timetable has Zawal at index 3 between Sunrise (2) and Zuhr Begins (4)
                val fajrS = PrayerTimeUtils.normalizeMosqueTime(times[0], PrayerType.FAJR) ?: continue
                val fajrJ = PrayerTimeUtils.normalizeMosqueTime(times[1], PrayerType.FAJR) ?: continue
                val sunrise = PrayerTimeUtils.normalizeMosqueTime(times[2], PrayerType.FAJR) ?: continue
                val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(times[4], PrayerType.DHUHR) ?: continue
                val dhuhrJ = PrayerTimeUtils.normalizeMosqueTime(times[5], PrayerType.DHUHR) ?: continue
                val asrS = PrayerTimeUtils.normalizeMosqueTime(times[6], PrayerType.ASR) ?: continue
                val asrJ = PrayerTimeUtils.normalizeMosqueTime(times[7], PrayerType.ASR) ?: continue
                val maghribS = PrayerTimeUtils.normalizeMosqueTime(times[8], PrayerType.MAGHRIB) ?: continue
                val maghribJ = PrayerTimeUtils.normalizeMosqueTime(times[9], PrayerType.MAGHRIB) ?: continue
                val ishaS = PrayerTimeUtils.normalizeMosqueTime(times[10], PrayerType.ISHA) ?: continue
                val ishaJ = PrayerTimeUtils.normalizeMosqueTime(times[11], PrayerType.ISHA) ?: continue
                return DailyTimetableEntity(
                    dateIso = dateIso,
                    fajrStart = fajrS, fajrJamaat = fajrJ,
                    sunrise = sunrise,
                    dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
                    asrStart = asrS, asrJamaat = asrJ,
                    maghribStart = maghribS, maghribJamaat = maghribJ,
                    ishaStart = ishaS, ishaJamaat = ishaJ,
                    hijriDate = "",
                    sourceLabel = sourceLabel,
                    fetchedAtMillis = System.currentTimeMillis()
                )
            } else if (times.size == 11) {
                val fajrS = PrayerTimeUtils.normalizeMosqueTime(times[0], PrayerType.FAJR) ?: continue
                val fajrJ = PrayerTimeUtils.normalizeMosqueTime(times[1], PrayerType.FAJR) ?: continue
                val sunrise = PrayerTimeUtils.normalizeMosqueTime(times[2], PrayerType.FAJR) ?: continue
                val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(times[3], PrayerType.DHUHR) ?: continue
                val dhuhrJ = PrayerTimeUtils.normalizeMosqueTime(times[4], PrayerType.DHUHR) ?: continue
                val asrS = PrayerTimeUtils.normalizeMosqueTime(times[5], PrayerType.ASR) ?: continue
                val asrJ = PrayerTimeUtils.normalizeMosqueTime(times[6], PrayerType.ASR) ?: continue
                val maghribS = PrayerTimeUtils.normalizeMosqueTime(times[7], PrayerType.MAGHRIB) ?: continue
                val maghribJ = PrayerTimeUtils.normalizeMosqueTime(times[8], PrayerType.MAGHRIB) ?: continue
                val ishaS = PrayerTimeUtils.normalizeMosqueTime(times[9], PrayerType.ISHA) ?: continue
                val ishaJ = PrayerTimeUtils.normalizeMosqueTime(times[10], PrayerType.ISHA) ?: continue
                return DailyTimetableEntity(
                    dateIso = dateIso,
                    fajrStart = fajrS, fajrJamaat = fajrJ,
                    sunrise = sunrise,
                    dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
                    asrStart = asrS, asrJamaat = asrJ,
                    maghribStart = maghribS, maghribJamaat = maghribJ,
                    ishaStart = ishaS, ishaJamaat = ishaJ,
                    hijriDate = "",
                    sourceLabel = sourceLabel,
                    fetchedAtMillis = System.currentTimeMillis()
                )
            }
        }
        return null
    }

    private fun extractDayNumberFromDateCell(cell: String): Int? {
        val m = Regex("""^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)?\s*0?([1-9]|[12]\d|3[01])(?:st|nd|rd|th)?\b""", RegexOption.IGNORE_CASE)
            .find(cell.trim())
        return m?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun cellMatchesTargetMonthYear(cell: String, targetMonth: Int?, targetYear: Int?): Boolean {
        val lower = cell.lowercase(Locale.UK)
        if (targetYear != null) {
            val yearMatch = Regex("""\b(20\d{2})\b""").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (yearMatch != null && yearMatch != targetYear) return false
        }
        if (targetMonth != null) {
            val months = listOf(
                1 to listOf("january", "jan"),
                2 to listOf("february", "feb"),
                3 to listOf("march", "mar"),
                4 to listOf("april", "apr"),
                5 to listOf("may"),
                6 to listOf("june", "jun"),
                7 to listOf("july", "jul"),
                8 to listOf("august", "aug"),
                9 to listOf("september", "sep", "sept"),
                10 to listOf("october", "oct"),
                11 to listOf("november", "nov"),
                12 to listOf("december", "dec")
            )
            val detectedMonth = months.firstOrNull { (_, names) ->
                names.any { n -> Regex("""\b$n\b""").containsMatchIn(lower) }
            }?.first
            if (detectedMonth != null && detectedMonth != targetMonth) return false
        }
        return true
    }

    private fun parseEmbeddedJsonTimings(
        html: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        fun jsonPair(keys: List<String>): Pair<String?, String?> {
            for (k in keys) {
                val startRegex = Regex("""["'](?:${k}|${k}_?start|${k}_?begins?)["']\s*:\s*["'](\d{1,2}:\d{2}(?:\s*(?:AM|PM|am|pm))?)["']""", RegexOption.IGNORE_CASE)
                val jamaatRegex = Regex("""["'](?:${k}_?jamaat|${k}_?iqamah|${k}_?congregation)["']\s*:\s*["'](\d{1,2}:\d{2}(?:\s*(?:AM|PM|am|pm))?)["']""", RegexOption.IGNORE_CASE)
                val start = startRegex.find(html)?.groupValues?.getOrNull(1)
                val jamaat = jamaatRegex.find(html)?.groupValues?.getOrNull(1)
                if (start != null) return start to jamaat
            }
            return null to null
        }

        val (fajrRaw, fajrJRaw) = jsonPair(listOf("fajr", "fajar"))
        val (sunriseRaw, _) = jsonPair(listOf("sunrise", "shurooq"))
        val (dhuhrRaw, dhuhrJRaw) = jsonPair(listOf("dhuhr", "zuhr", "zohr"))
        val (asrRaw, asrJRaw) = jsonPair(listOf("asr"))
        val (maghribRaw, maghribJRaw) = jsonPair(listOf("maghrib", "magrib"))
        val (ishaRaw, ishaJRaw) = jsonPair(listOf("isha", "esha"))

        val fajrS = fajrRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) } ?: return null
        val sunrise = sunriseRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) } ?: return null
        val dhuhrS = dhuhrRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) } ?: return null
        val asrS = asrRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) } ?: return null
        val maghribS = maghribRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) } ?: return null
        val ishaS = ishaRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) } ?: return null

        val fajrJ = fajrJRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR)
        val dhuhrJ = dhuhrJRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR)
        val asrJ = asrJRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR)
        val maghribJ = maghribJRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB)
        val ishaJ = ishaJRaw?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA)

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrS, fajrJamaat = fajrJ,
            sunrise = sunrise,
            dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
            asrStart = asrS, asrJamaat = asrJ,
            maghribStart = maghribS, maghribJamaat = maghribJ,
            ishaStart = ishaS, ishaJamaat = ishaJ,
            hijriDate = "",
            sourceLabel = sourceLabel,
            fetchedAtMillis = System.currentTimeMillis()
        )
    }

    private fun parseByPrayerLabels(
        text: String,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        val fajrTimes = extractTimesNearLabel(text, listOf("fajr", "fajar"))
        val sunriseTimes = extractTimesNearLabel(text, listOf("sunrise", "shurooq", "sun rise"))
        val dhuhrTimes = extractTimesNearLabel(text, listOf("dhuhr", "zuhr", "zohr", "juhr"))
        val asrTimes = extractTimesNearLabel(text, listOf("asr"))
        val maghribTimes = extractTimesNearLabel(text, listOf("maghrib", "magrib"))
        val ishaTimes = extractTimesNearLabel(text, listOf("isha", "esha"))

        val fajrS = fajrTimes.getOrNull(0)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) } ?: return null
        val sunrise = sunriseTimes.getOrNull(0)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) } ?: return null
        val dhuhrS = dhuhrTimes.getOrNull(0)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) } ?: return null
        val asrS = asrTimes.getOrNull(0)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) } ?: return null
        val maghribS = maghribTimes.getOrNull(0)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) } ?: return null
        val ishaS = ishaTimes.getOrNull(0)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) } ?: return null

        val fajrJ = fajrTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR)
        val dhuhrJ = dhuhrTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR)
        val asrJ = asrTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR)
        val maghribJ = maghribTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB)
        val ishaJ = ishaTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) }
            ?: PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA)

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrS, fajrJamaat = fajrJ,
            sunrise = sunrise,
            dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
            asrStart = asrS, asrJamaat = asrJ,
            maghribStart = maghribS, maghribJamaat = maghribJ,
            ishaStart = ishaS, ishaJamaat = ishaJ,
            hijriDate = "",
            sourceLabel = sourceLabel,
            fetchedAtMillis = System.currentTimeMillis()
        )
    }

    private fun extractTimesNearLabel(text: String, labels: List<String>): List<String> {
        val labelAlternation = labels.joinToString("|")
        val regex = Regex(
            """(?i)\b(?:$labelAlternation)\b[^\n\r]{0,90}""",
            setOf(RegexOption.IGNORE_CASE)
        )
        val timeRegex = Regex("""\b\d{1,2}[:.]\d{2}(?:\s*(?:AM|PM|am|pm))?\b""")
        for (match in regex.findAll(text)) {
            val found = timeRegex.findAll(match.value).map { it.value }.toList()
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    private fun extractTimeToken(text: String): String? =
        Regex("""\b\d{1,2}[:.]\d{2}(?:\s*(?:AM|PM|am|pm))?\b""").find(text)?.value

    private fun stripTags(raw: String): String =
        raw.replace(Regex("""<[^>]+>"""), " ")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")

    private fun stripTagsToLines(html: String): String =
        html.replace(Regex("""(?is)<script.*?</script>"""), "\n")
            .replace(Regex("""(?is)<style.*?</style>"""), "\n")
            .replace(Regex("""(?i)</?(tr|div|li|p|br|h[1-6])[^>]*>"""), "\n")
            .replace(Regex("""<[^>]+>"""), " ")
            .replace("&nbsp;", " ")
            .replace(Regex("""[ \t]+"""), " ")

    private fun cleanApiTime(raw: String): String? {
        val match = Regex("""(\d{1,2}:\d{2})""").find(raw) ?: return null
        val parts = match.groupValues[1].split(":")
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun formatAlAdhanHijri(hijri: AlAdhanHijri?): String {
        if (hijri == null || hijri.day.isBlank() || hijri.year.isBlank()) return ""
        val dayNum = hijri.day.toIntOrNull() ?: hijri.day
        val monthEn = hijri.month?.en.orEmpty()
        return "$dayNum $monthEn ${hijri.year} AH".trim()
    }
}

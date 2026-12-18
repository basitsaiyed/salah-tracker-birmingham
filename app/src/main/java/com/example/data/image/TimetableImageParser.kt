package com.example.data.image

import android.content.Context
import android.net.Uri
import com.example.data.local.ParsedDayTimetable
import com.example.data.local.StoredMonthlyImageTimetable
import com.example.data.local.MonthlyImageTimetableStore
import com.example.domain.model.PrayerType
import com.example.util.PrayerTimeUtils
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrToken(
    val text: String,
    val left: Int,
    val top: Int,
    val bottom: Int
) {
    val centerY: Float get() = (top + bottom) / 2f
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

sealed class ImageParseOutcome {
    data class Success(val timetable: StoredMonthlyImageTimetable) : ImageParseOutcome()
    data class Error(val message: String) : ImageParseOutcome()
}

object TimetableImageParser {

    suspend fun parseFromUri(
        context: Context,
        imageUri: Uri,
        targetMonthKey: String,
        todayIso: String
    ): ImageParseOutcome = withContext(Dispatchers.IO) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val inputImage = InputImage.fromFilePath(context, imageUri)
            val visionText = suspendCancellableCoroutine { cont ->
                recognizer.process(inputImage)
                    .addOnSuccessListener { result -> cont.resume(result) }
                    .addOnFailureListener { error -> cont.resumeWithException(error) }
            }

            val tokens = mutableListOf<OcrToken>()
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    if (line.elements.isNotEmpty()) {
                        for (element in line.elements) {
                            val box = element.boundingBox ?: line.boundingBox ?: block.boundingBox
                            if (box != null && element.text.isNotBlank()) {
                                tokens.add(
                                    OcrToken(
                                        text = element.text.trim(),
                                        left = box.left,
                                        top = box.top,
                                        bottom = box.bottom
                                    )
                                )
                            }
                        }
                    } else {
                        val box = line.boundingBox ?: block.boundingBox
                        if (box != null && line.text.isNotBlank()) {
                            tokens.add(
                                OcrToken(
                                    text = line.text.trim(),
                                    left = box.left,
                                    top = box.top,
                                    bottom = box.bottom
                                )
                            )
                        }
                    }
                }
            }

            val rawFallbackText = visionText.text
            parseOcrTokens(
                tokens = tokens,
                rawText = rawFallbackText,
                targetMonthKey = targetMonthKey,
                todayIso = todayIso
            )
        } catch (t: Throwable) {
            ImageParseOutcome.Error(
                "Could not read the selected image (${t.message ?: "OCR error"}). Try a clearer timetable screenshot."
            )
        } finally {
            runCatching { recognizer.close() }
        }
    }

    internal fun parseOcrTokens(
        tokens: List<OcrToken>,
        rawText: String,
        targetMonthKey: String,
        todayIso: String
    ): ImageParseOutcome {
        val rows = clusterIntoVisualRows(tokens)
        val parsedDays = mutableMapOf<Int, ParsedDayTimetable>()

        for (rowTokens in rows) {
            val rowDay = parseMonthlyRow(rowTokens)
            if (rowDay != null && rowDay.dayOfMonth in 1..31) {
                parsedDays.putIfAbsent(rowDay.dayOfMonth, rowDay)
            }
        }

        // Fallback: if visual clustering missed rows due to slight tilt, try raw line-by-line monthly parse
        if (parsedDays.size < 2) {
            for (line in rawText.lines()) {
                val syntheticTokens = line.trim().split(Regex("""\s+"""))
                    .filter { it.isNotBlank() }
                    .mapIndexed { idx, word -> OcrToken(word, left = idx * 40, top = 0, bottom = 20) }
                val rowDay = parseMonthlyRow(syntheticTokens)
                if (rowDay != null && rowDay.dayOfMonth in 1..31) {
                    parsedDays.putIfAbsent(rowDay.dayOfMonth, rowDay)
                }
            }
        }

        if (parsedDays.isNotEmpty()) {
            return ImageParseOutcome.Success(
                StoredMonthlyImageTimetable(
                    monthKey = targetMonthKey,
                    monthDisplayName = MonthlyImageTimetableStore.formatMonthDisplay(targetMonthKey),
                    uploadedAtMillis = System.currentTimeMillis(),
                    days = parsedDays.values.sortedBy { it.dayOfMonth }
                )
            )
        }

        // Single-day screenshot fallback (e.g. screenshot of a mosque daily widget)
        val reconstructedText = if (rows.isNotEmpty()) {
            rows.joinToString("\n") { row -> row.joinToString(" ") { it.text } }
        } else {
            rawText
        }
        val singleDay = parseSingleDayFromText(reconstructedText, targetMonthKey, todayIso)
        if (singleDay != null) {
            return ImageParseOutcome.Success(
                StoredMonthlyImageTimetable(
                    monthKey = targetMonthKey,
                    monthDisplayName = MonthlyImageTimetableStore.formatMonthDisplay(targetMonthKey),
                    uploadedAtMillis = System.currentTimeMillis(),
                    days = listOf(singleDay)
                )
            )
        }

        return ImageParseOutcome.Error(
            "No prayer times detected in that image. Upload a clear monthly timetable table or daily prayer schedule."
        )
    }

    internal fun clusterIntoVisualRows(tokens: List<OcrToken>): List<List<OcrToken>> {
        if (tokens.isEmpty()) return emptyList()
        val sortedByY = tokens.sortedBy { it.centerY }
        val heights = sortedByY.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2].toFloat()
        val yTolerance = maxOf(10f, medianHeight * 0.6f)

        val clusters = mutableListOf<MutableList<OcrToken>>()
        val clusterMeans = mutableListOf<Float>()

        for (token in sortedByY) {
            var matchedIndex = -1
            var bestDistance = Float.MAX_VALUE
            for (i in clusterMeans.indices) {
                val dist = kotlin.math.abs(token.centerY - clusterMeans[i])
                if (dist <= yTolerance && dist < bestDistance) {
                    bestDistance = dist
                    matchedIndex = i
                }
            }
            if (matchedIndex >= 0) {
                val list = clusters[matchedIndex]
                list.add(token)
                clusterMeans[matchedIndex] = list.map { it.centerY }.average().toFloat()
            } else {
                clusters.add(mutableListOf(token))
                clusterMeans.add(token.centerY)
            }
        }

        return clusters.map { row -> row.sortedBy { it.left } }
    }

    private fun parseMonthlyRow(rowTokens: List<OcrToken>): ParsedDayTimetable? {
        if (rowTokens.size < 7) return null

        // Merge standalone "AM"/"PM" tokens with the preceding time token
        val normalizedTokens = mutableListOf<String>()
        for (token in rowTokens) {
            val cleaned = cleanOcrToken(token.text)
            if ((cleaned.equals("AM", ignoreCase = true) || cleaned.equals("PM", ignoreCase = true)) &&
                normalizedTokens.isNotEmpty() &&
                extractTimeToken(normalizedTokens.last()) != null
            ) {
                normalizedTokens[normalizedTokens.lastIndex] = "${normalizedTokens.last()} $cleaned"
            } else {
                normalizedTokens.add(cleaned)
            }
        }

        val firstTimeIdx = normalizedTokens.indexOfFirst { extractTimeToken(it) != null }
        if (firstTimeIdx <= 0) return null

        // Extract day-of-month from tokens preceding the first time column
        val prefixTokens = normalizedTokens.subList(0, firstTimeIdx)
        val dayOfMonth = prefixTokens.firstNotNullOfOrNull { tok ->
            Regex("""^0?([1-9]|[12]\d|3[01])(?:st|nd|rd|th)?$""", RegexOption.IGNORE_CASE)
                .matchEntire(tok.trim())
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
        } ?: return null

        val times = normalizedTokens.drop(firstTimeIdx).mapNotNull { extractTimeToken(it) }
        return buildParsedDayFromTimes(dayOfMonth, times)
    }

    private fun buildParsedDayFromTimes(dayOfMonth: Int, times: List<String>): ParsedDayTimetable? {
        return when {
            times.size >= 11 -> {
                val fajrS = PrayerTimeUtils.normalizeMosqueTime(times[0], PrayerType.FAJR) ?: return null
                val fajrJ = PrayerTimeUtils.normalizeMosqueTime(times[1], PrayerType.FAJR) ?: return null
                val sunrise = PrayerTimeUtils.normalizeMosqueTime(times[2], PrayerType.FAJR) ?: return null
                val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(times[3], PrayerType.DHUHR) ?: return null
                val dhuhrJ = PrayerTimeUtils.normalizeMosqueTime(times[4], PrayerType.DHUHR) ?: return null
                val asrS = PrayerTimeUtils.normalizeMosqueTime(times[5], PrayerType.ASR) ?: return null
                val asrJ = PrayerTimeUtils.normalizeMosqueTime(times[6], PrayerType.ASR) ?: return null
                val maghribS = PrayerTimeUtils.normalizeMosqueTime(times[7], PrayerType.MAGHRIB) ?: return null
                val maghribJ = PrayerTimeUtils.normalizeMosqueTime(times[8], PrayerType.MAGHRIB) ?: return null
                val ishaS = PrayerTimeUtils.normalizeMosqueTime(times[9], PrayerType.ISHA) ?: return null
                val ishaJ = PrayerTimeUtils.normalizeMosqueTime(times[10], PrayerType.ISHA) ?: return null
                ParsedDayTimetable(
                    dayOfMonth = dayOfMonth,
                    fajrStart = fajrS, fajrJamaat = fajrJ,
                    sunrise = sunrise,
                    dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
                    asrStart = asrS, asrJamaat = asrJ,
                    maghribStart = maghribS, maghribJamaat = maghribJ,
                    ishaStart = ishaS, ishaJamaat = ishaJ
                )
            }
            times.size == 10 -> {
                // Handle tables where Maghrib shares 1 column (Start == Jama'at or +3m)
                val fajrS = PrayerTimeUtils.normalizeMosqueTime(times[0], PrayerType.FAJR) ?: return null
                val fajrJ = PrayerTimeUtils.normalizeMosqueTime(times[1], PrayerType.FAJR) ?: return null
                val sunrise = PrayerTimeUtils.normalizeMosqueTime(times[2], PrayerType.FAJR) ?: return null
                val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(times[3], PrayerType.DHUHR) ?: return null
                val dhuhrJ = PrayerTimeUtils.normalizeMosqueTime(times[4], PrayerType.DHUHR) ?: return null
                val asrS = PrayerTimeUtils.normalizeMosqueTime(times[5], PrayerType.ASR) ?: return null
                val asrJ = PrayerTimeUtils.normalizeMosqueTime(times[6], PrayerType.ASR) ?: return null
                val maghribS = PrayerTimeUtils.normalizeMosqueTime(times[7], PrayerType.MAGHRIB) ?: return null
                val ishaS = PrayerTimeUtils.normalizeMosqueTime(times[8], PrayerType.ISHA) ?: return null
                val ishaJ = PrayerTimeUtils.normalizeMosqueTime(times[9], PrayerType.ISHA) ?: return null
                ParsedDayTimetable(
                    dayOfMonth = dayOfMonth,
                    fajrStart = fajrS, fajrJamaat = fajrJ,
                    sunrise = sunrise,
                    dhuhrStart = dhuhrS, dhuhrJamaat = dhuhrJ,
                    asrStart = asrS, asrJamaat = asrJ,
                    maghribStart = maghribS,
                    maghribJamaat = PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB),
                    ishaStart = ishaS, ishaJamaat = ishaJ
                )
            }
            times.size == 6 -> {
                val fajrS = PrayerTimeUtils.normalizeMosqueTime(times[0], PrayerType.FAJR) ?: return null
                val sunrise = PrayerTimeUtils.normalizeMosqueTime(times[1], PrayerType.FAJR) ?: return null
                val dhuhrS = PrayerTimeUtils.normalizeMosqueTime(times[2], PrayerType.DHUHR) ?: return null
                val asrS = PrayerTimeUtils.normalizeMosqueTime(times[3], PrayerType.ASR) ?: return null
                val maghribS = PrayerTimeUtils.normalizeMosqueTime(times[4], PrayerType.MAGHRIB) ?: return null
                val ishaS = PrayerTimeUtils.normalizeMosqueTime(times[5], PrayerType.ISHA) ?: return null
                ParsedDayTimetable(
                    dayOfMonth = dayOfMonth,
                    fajrStart = fajrS, fajrJamaat = PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR),
                    sunrise = sunrise,
                    dhuhrStart = dhuhrS, dhuhrJamaat = PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR),
                    asrStart = asrS, asrJamaat = PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR),
                    maghribStart = maghribS, maghribJamaat = PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB),
                    ishaStart = ishaS, ishaJamaat = PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA)
                )
            }
            else -> null
        }
    }

    private fun parseSingleDayFromText(
        text: String,
        targetMonthKey: String,
        todayIso: String
    ): ParsedDayTimetable? {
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

        val dayOfMonth = if (todayIso.startsWith(targetMonthKey)) {
            todayIso.split("-").getOrNull(2)?.toIntOrNull() ?: 1
        } else 1

        return ParsedDayTimetable(
            dayOfMonth = dayOfMonth,
            fajrStart = fajrS,
            fajrJamaat = fajrTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.FAJR) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(fajrS, PrayerType.FAJR),
            sunrise = sunrise,
            dhuhrStart = dhuhrS,
            dhuhrJamaat = dhuhrTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.DHUHR) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrS, PrayerType.DHUHR),
            asrStart = asrS,
            asrJamaat = asrTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ASR) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(asrS, PrayerType.ASR),
            maghribStart = maghribS,
            maghribJamaat = maghribTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.MAGHRIB) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(maghribS, PrayerType.MAGHRIB),
            ishaStart = ishaS,
            ishaJamaat = ishaTimes.getOrNull(1)?.let { PrayerTimeUtils.normalizeMosqueTime(it, PrayerType.ISHA) }
                ?: PrayerTimeUtils.defaultJamaatFromStart(ishaS, PrayerType.ISHA)
        )
    }

    private fun cleanOcrToken(raw: String): String {
        val trimmed = raw.trim().replace(';', ':')
        val looksLikeTimeOrNumber = trimmed.any { it.isDigit() } || trimmed.contains(':')
        return if (looksLikeTimeOrNumber) {
            trimmed.replace('O', '0').replace('o', '0')
        } else {
            trimmed
        }
    }

    private fun extractTimeToken(text: String): String? {
        val candidate = Regex("""\b(\d{1,2})[:.](\d{2})(?:\s*(AM|PM|am|pm))?\b""")
            .find(text) ?: return null
        val hour = candidate.groupValues[1].toIntOrNull() ?: return null
        val minute = candidate.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return candidate.value.replace('.', ':')
    }

    private fun extractTimesNearLabel(text: String, labels: List<String>): List<String> {
        val labelAlternation = labels.joinToString("|")
        val regex = Regex("""(?i)\b(?:$labelAlternation)\b[^\n\r]{0,90}""")
        val timeRegex = Regex("""\b\d{1,2}[:.]\d{2}(?:\s*(?:AM|PM|am|pm))?\b""")
        for (match in regex.findAll(text)) {
            val found = timeRegex.findAll(match.value).mapNotNull { extractTimeToken(it.value) }.toList()
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }
}

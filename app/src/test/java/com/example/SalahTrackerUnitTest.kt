package com.example

import com.example.data.export.DataExporter
import com.example.data.image.ImageParseOutcome
import com.example.data.image.OcrToken
import com.example.data.image.TimetableImageParser
import com.example.data.local.DailyTimetableEntity
import com.example.data.local.MonthlyImageTimetableStore
import com.example.data.local.PrayerCompletionEntity
import com.example.data.local.QadaActivityLogEntity
import com.example.data.local.QadaEntryEntity
import com.example.data.remote.AlAdhanApi
import com.example.data.remote.AlAdhanResponse
import com.example.data.remote.TimetableScraper
import com.example.domain.model.PrayerType
import com.example.domain.model.UserPreferences
import com.example.notifications.FcmSalahPayloadParser
import com.example.notifications.PrayerNotificationScheduler
import com.example.util.PrayerTimeUtils
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SalahTrackerUnitTest {

    private val dummyApi = object : AlAdhanApi {
        override suspend fun getTimingsByCoordinates(
            ddMmYyyy: String,
            latitude: Double,
            longitude: Double,
            method: Int,
            school: Int,
            timezone: String
        ) = AlAdhanResponse()

        override suspend fun getTimingsByCity(
            ddMmYyyy: String,
            city: String,
            country: String,
            method: Int,
            school: Int
        ) = AlAdhanResponse()
    }

    private val scraper = TimetableScraper(OkHttpClient(), dummyApi)

    @Test
    fun parseMosqueMonthlyTableExtractsCorrectDayAndPmTimes() {
        val html = """
            <table>
              <tr><th>Date</th><th>Fajr</th><th>Jamaat</th><th>Sunrise</th><th>Dhuhr</th><th>Jamaat</th><th>Asr</th><th>Jamaat</th><th>Maghrib</th><th>Jamaat</th><th>Isha</th><th>Jamaat</th></tr>
              <tr><td>26</td><td>6:18</td><td>6:45</td><td>7:48</td><td>12:00</td><td>1:15</td><td>2:14</td><td>2:45</td><td>4:01</td><td>4:04</td><td>5:40</td><td>7:15</td></tr>
            </table>
        """.trimIndent()

        val parsed = scraper.parseMosqueHtml(html, "2026-11-26", isTargetToday = true)
        assertNotNull(parsed)
        assertEquals("06:18", parsed!!.fajrStart)
        assertEquals("06:45", parsed.fajrJamaat)
        assertEquals("07:48", parsed.sunrise)
        assertEquals("12:00", parsed.dhuhrStart)
        assertEquals("13:15", parsed.dhuhrJamaat)
        assertEquals("14:14", parsed.asrStart)
        assertEquals("14:45", parsed.asrJamaat)
        assertEquals("16:01", parsed.maghribStart)
        assertEquals("16:04", parsed.maghribJamaat)
        assertEquals("17:40", parsed.ishaStart)
        assertEquals("19:15", parsed.ishaJamaat)
    }

    @Test
    fun parseMosqueDailyWidgetLabelsExtractsTimes() {
        val html = """
            <div class="prayer-widget">
              <div>Fajr Begins 6:18 AM Jamaat 6:45 AM</div>
              <div>Sunrise 7:48 AM</div>
              <div>Dhuhr Begins 12:00 PM Jamaat 1:15 PM</div>
              <div>Asr Begins 2:14 PM Jamaat 2:45 PM</div>
              <div>Maghrib Begins 4:01 PM Jamaat 4:04 PM</div>
              <div>Isha Begins 5:40 PM Jamaat 7:15 PM</div>
            </div>
        """.trimIndent()

        val parsed = scraper.parseMosqueHtml(html, "2026-11-26", isTargetToday = true)
        assertNotNull(parsed)
        assertEquals("06:18", parsed!!.fajrStart)
        assertEquals("13:15", parsed.dhuhrJamaat)
        assertEquals("19:15", parsed.ishaJamaat)
    }

    @Test
    fun secondarySiteDiscoveryAndEmbeddedJsonParsingWorkForMasjid247() {
        val directoryHtml = """
            <html><body>
              <a href="/masjid/other-mosque">Other Mosque</a>
              <a href="/masjid/birmingham-central-mosque">Birmingham Central Mosque</a>
            </body></html>
        """.trimIndent()
        val link = scraper.findBirminghamCentralLink(directoryHtml, "https://www.masjid247.com")
        assertEquals("https://www.masjid247.com/masjid/birmingham-central-mosque", link)

        val pageHtml = """
            <script>
              window.__TIMINGS__ = {
                "fajr_start": "6:24", "fajr_jamaat": "6:50",
                "sunrise": "7:56",
                "dhuhr_start": "12:03", "dhuhr_jamaat": "1:15",
                "asr_start": "2:09", "asr_jamaat": "2:45",
                "maghrib_start": "3:56", "maghrib_jamaat": "3:59",
                "isha_start": "5:37", "isha_jamaat": "7:15"
              };
            </script>
        """.trimIndent()
        val parsed = scraper.parseSecondarySiteHtml(
            html = pageHtml,
            dateIso = "2026-12-06",
            isTargetToday = true,
            sourceLabel = "Masjid 24/7 (Birmingham Central)"
        )
        assertNotNull(parsed)
        assertEquals("Masjid 24/7 (Birmingham Central)", parsed!!.sourceLabel)
        assertEquals("06:24", parsed.fajrStart)
        assertEquals("13:15", parsed.dhuhrJamaat)
        assertEquals("15:56", parsed.maghribStart)
        assertEquals("19:15", parsed.ishaJamaat)
    }

    @Test
    fun centralMosqueHomepageCardsAndMonthlyZawalTableParseExactDec14Times() {
        val homepageHtml = """
            <div class="prayer-time prayer-fajr highlight">
              <h3 class="mptt-sec-title" id="fajrRamadhan">Fajr</h3>
              <div class="prayer-start">6:42 AM</div>
              <div class="prayer-jamaat">7:00 AM</div>
            </div>
            <div class="prayer-time prayer-sunrise">
              <h3 class="mptt-sec-title" id="Sunrise">Sunrise</h3>
              <div class="prayer-start">8:11 AM</div>
            </div>
            <div class="prayer-time prayer-zuhr">
              <h3 class="mptt-sec-title" id="Zuhr">Zuhr</h3>
              <div class="prayer-start">12:07 PM</div>
              <div class="prayer-jamaat">1:15 PM</div>
            </div>
            <div class="prayer-time prayer-asr">
              <h3 class="mptt-sec-title" id="Asr">Asr</h3>
              <div class="prayer-start">2:07 PM</div>
              <div class="prayer-jamaat">2:45 PM</div>
            </div>
            <div class="prayer-time prayer-maghrib">
              <h3 class="mptt-sec-title" id="Maghrib">Maghrib</h3>
              <div class="prayer-start">3:53 PM</div>
              <div class="prayer-jamaat">3:56 PM</div>
            </div>
            <div class="prayer-time prayer-isha">
              <h3 class="mptt-sec-title" id="Isha">Isha</h3>
              <div class="prayer-start">5:33 PM</div>
              <div class="prayer-jamaat">7:15 PM</div>
            </div>
        """.trimIndent()

        val cardParsed = scraper.parseCentralMosqueCards(homepageHtml, "2026-12-14", "Birmingham Central Mosque")
        assertNotNull(cardParsed)
        assertEquals("06:42", cardParsed!!.fajrStart)
        assertEquals("07:00", cardParsed.fajrJamaat)
        assertEquals("08:11", cardParsed.sunrise)
        assertEquals("12:07", cardParsed.dhuhrStart)
        assertEquals("13:15", cardParsed.dhuhrJamaat)
        assertEquals("14:07", cardParsed.asrStart)
        assertEquals("14:45", cardParsed.asrJamaat)
        assertEquals("15:53", cardParsed.maghribStart)
        assertEquals("15:56", cardParsed.maghribJamaat)
        assertEquals("17:33", cardParsed.ishaStart)
        assertEquals("19:15", cardParsed.ishaJamaat)

        val monthlyHtml = """
            <table>
              <tr><th>Date</th><th>Day</th><th>Begins</th><th>Jamat</th><th>Sunrise</th><th>Zawal</th><th>Begins</th><th>Jamat</th><th>Begins</th><th>Jamat</th><th>Begins</th><th>Jamat</th><th>Begins</th><th>Jamat</th></tr>
              <tr><td>14th November 2026</td><td>Sat</td><td>6:00 AM</td><td>6:30 AM</td><td>7:30 AM</td><td>11:45AM</td><td>11:50 AM</td><td>1:15 PM</td><td>1:55 PM</td><td>2:30 PM</td><td>4:10 PM</td><td>4:13 PM</td><td>5:50 PM</td><td>7:15 PM</td></tr>
              <tr><td>14th December 2026</td><td>Mon</td><td>6:42 AM</td><td>7:00 AM</td><td>8:11 AM</td><td>12:02PM</td><td>12:07 PM</td><td>1:15 PM</td><td>2:07 PM</td><td>2:45 PM</td><td>3:53 PM</td><td>3:56 PM</td><td>5:33 PM</td><td>7:15 PM</td></tr>
            </table>
        """.trimIndent()

        val monthlyParsed = scraper.parseMosqueHtml(monthlyHtml, "2026-12-14", isTargetToday = false)
        assertNotNull(monthlyParsed)
        assertEquals("06:42", monthlyParsed!!.fajrStart)
        assertEquals("08:11", monthlyParsed.sunrise)
        assertEquals("12:07", monthlyParsed.dhuhrStart) // Must skip 12:02PM Zawal!
        assertEquals("13:15", monthlyParsed.dhuhrJamaat)
        assertEquals("15:56", monthlyParsed.maghribJamaat)
        assertEquals("17:33", monthlyParsed.ishaStart)
        assertEquals("19:15", monthlyParsed.ishaJamaat)
    }

    @Test
    fun masjid247CdnJsonWithBomParsesExactDayAndIgnoresWrongMonth() {
        val json = "\uFEFF" + """
            {
              "masjidId": 155,
              "name": "Birmingham Central Mosque",
              "year": 2026,
              "month": 12,
              "days": [
                {
                  "date": "14",
                  "hijriDate": { "formattedDate": "5 Rajab 1448" },
                  "begFajr": "06:42",
                  "jamFajr": "07:00",
                  "sunrise": "",
                  "begDhuhr": "12:07",
                  "jamDhuhr": "13:15",
                  "begAsar": "14:07",
                  "jamAsar": "14:45",
                  "begMaghrib": "15:53",
                  "jamMaghrib": "15:56",
                  "begEsha": "17:33",
                  "jamEsha": "19:15"
                }
              ]
            }
        """.trimIndent()

        val parsed = scraper.parseMasjid247Json(json, "2026-12-14")
        assertNotNull(parsed)
        assertEquals("06:42", parsed!!.fajrStart)
        assertEquals("07:00", parsed.fajrJamaat)
        assertEquals("12:07", parsed.dhuhrStart)
        assertEquals("13:15", parsed.dhuhrJamaat)
        assertEquals("15:56", parsed.maghribJamaat)
        assertEquals("17:33", parsed.ishaStart)
        assertEquals("19:15", parsed.ishaJamaat)
        assertEquals("5 Rajab 1448 AH", parsed.hijriDate)

        // Wrong month must not match
        assertEquals(null, scraper.parseMasjid247Json(json, "2026-11-14"))
    }

    @Test
    fun pillarsBannerDoesNotCorruptIshaStartTime() {
        val pillarsHtml = """
            <div>Next jamaat is Isha at Birmingham Central Mosque 6:45 pm</div>
            <div>Fajr, athan 06:42, iqama 07:00</div>
            <div>Sunrise, athan 08:11</div>
            <div>Dhuhr, athan 12:07, iqama 13:15</div>
            <div>Asr, athan 14:07, iqama 14:45</div>
            <div>Maghrib, athan 15:53, iqama 15:55</div>
            <div>Isha, athan 17:33, iqama 18:45</div>
        """.trimIndent()

        val parsed = scraper.parseSecondarySiteHtml(
            html = pillarsHtml,
            dateIso = "2026-12-14",
            isTargetToday = true,
            sourceLabel = "Pillars (Birmingham Central)"
        )
        assertNotNull(parsed)
        assertEquals("17:33", parsed!!.ishaStart)

        val cityHtml = """"2026-12-14": "06:42 08:11 12:07 - 14:07 15:53 17:33""""
        val cityParsed = scraper.parsePillarsCityScheduleJson(cityHtml, "2026-12-14", "Pillars (Birmingham)")
        assertNotNull(cityParsed)
        assertEquals("06:42", cityParsed!!.fajrStart)
        assertEquals("08:11", cityParsed.sunrise)
        assertEquals("12:07", cityParsed.dhuhrStart)
        assertEquals("14:07", cityParsed.asrStart)
        assertEquals("15:53", cityParsed.maghribStart)
        assertEquals("17:33", cityParsed.ishaStart)
    }

    @Test
    fun imageParserExtractsMonthlyTableRowsFromSpatialOcrTokens() {
        val row6 = listOf(
            "6", "Sun", "26", "6:28", "6:55", "8:02", "12:04", "1:15", "2:07", "2:45", "3:54", "3:57", "5:35", "7:15"
        ).mapIndexed { i, text -> OcrToken(text, left = 20 + i * 60, top = 120, bottom = 140) }

        val row7 = listOf(
            "7", "Mon", "27", "6:29", "6:55", "8:03", "12:05", "1:15", "2:07", "2:45", "3:53", "3:56", "5:35", "7:15"
        ).mapIndexed { i, text -> OcrToken(text, left = 20 + i * 60, top = 160, bottom = 180) }

        val outcome = TimetableImageParser.parseOcrTokens(
            tokens = row6 + row7,
            rawText = "",
            targetMonthKey = "2026-12",
            todayIso = "2026-12-06"
        )
        assertTrue(outcome is ImageParseOutcome.Success)
        val stored = (outcome as ImageParseOutcome.Success).timetable
        assertEquals("2026-12", stored.monthKey)
        assertEquals("December 2026", stored.monthDisplayName)
        assertEquals(2, stored.days.size)
        val day6 = stored.days.first { it.dayOfMonth == 6 }
        assertEquals("06:28", day6.fajrStart)
        assertEquals("06:55", day6.fajrJamaat)
        assertEquals("08:02", day6.sunrise)
        assertEquals("13:15", day6.dhuhrJamaat)
        assertEquals("15:54", day6.maghribStart)
        assertEquals("19:15", day6.ishaJamaat)
    }

    @Test
    fun monthlyImageTimetableExpiresAfterItsMonthEnds() {
        assertFalse(MonthlyImageTimetableStore.isExpired("2026-12", "2026-12-06"))
        assertFalse(MonthlyImageTimetableStore.isExpired("2026-12", "2026-12-31"))
        assertTrue(MonthlyImageTimetableStore.isExpired("2026-12", "2027-01-01"))
        assertFalse(MonthlyImageTimetableStore.isExpired("2027-01", "2026-12-31"))
        assertTrue(MonthlyImageTimetableStore.isDateInMonth("2026-12-31", "2026-12"))
        assertFalse(MonthlyImageTimetableStore.isDateInMonth("2027-01-01", "2026-12"))
        assertEquals("31 Dec 2026", MonthlyImageTimetableStore.formatMonthExpiryLabel("2026-12"))
    }

    @Test
    fun timeFormattingSupportsBoth12And24Hour() {
        assertEquals("4:01 PM", PrayerTimeUtils.formatTimeDisplay("16:01", use24Hour = false))
        assertEquals("16:01", PrayerTimeUtils.formatTimeDisplay("16:01", use24Hour = true))
        assertEquals("6:18 AM", PrayerTimeUtils.formatTimeDisplay("06:18", use24Hour = false))
        assertEquals("in 46 min", PrayerTimeUtils.formatCountdown(46))
        assertEquals("in 1h 15m", PrayerTimeUtils.formatCountdown(75))
        assertEquals("13:15", PrayerTimeUtils.normalizeMosqueTime("1:15", PrayerType.DHUHR))
    }

    @Test
    fun csvAndSummaryExportFormatRecordsSafely() {
        val completions = listOf(
            PrayerCompletionEntity("2026-11-26", "FAJR", isPrayed = true, isJamaat = true, updatedAtMillis = 1_700_000_000_000L)
        )
        val qadaEntries = listOf(
            QadaEntryEntity(1L, "ASR", "2026-11-25", "Work, \"late shift\"", isCompleted = false, createdAtMillis = 1_700_000_000_000L)
        )
        val logs = listOf(
            QadaActivityLogEntity(1L, 1L, "ASR", "2026-11-25", "Work, \"late shift\"", "ADDED", 1_700_000_000_000L)
        )

        val csv = DataExporter.buildCsvReport(completions, qadaEntries, logs)
        assertTrue(csv.contains("Daily Salah,2026-11-26,FAJR,Prayed (Jama'at),Yes"))
        assertTrue(csv.contains("\"Work, \"\"late shift\"\"\""))

        val summary = DataExporter.buildTextSummary(completions, qadaEntries)
        assertTrue(summary.contains("Daily Prayers Logged: 1 (1 in Jama'at)"))
        assertTrue(summary.contains("Qada Remaining: 1"))
    }

    @Test
    fun notificationAlertsScheduleAtExactStartAndTwentyMinutesBeforeNextPrayer() {
        val dec14 = DailyTimetableEntity(
            dateIso = "2026-12-14",
            hijriDate = "5 Rajab 1448 AH",
            fajrStart = "06:42",
            fajrJamaat = "07:00",
            sunrise = "08:11",
            dhuhrStart = "12:07",
            dhuhrJamaat = "13:15",
            asrStart = "14:07",
            asrJamaat = "14:45",
            maghribStart = "15:53",
            maghribJamaat = "15:56",
            ishaStart = "17:33",
            ishaJamaat = "19:15",
            sourceLabel = "Birmingham Central Mosque",
            fetchedAtMillis = 1L
        )
        val dec15 = dec14.copy(dateIso = "2026-12-15", fajrStart = "06:43")
        val prefs = UserPreferences(
            use24HourFormat = false,
            useBirminghamClock = true,
            notifyPrayerStart = true,
            notifyEndingSoon = true
        )
        val nowBeforeFajr = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-14", "06:00", true)!!

        val alerts = PrayerNotificationScheduler.computeUpcomingAlerts(
            timetables = listOf(dec14, dec15),
            prefs = prefs,
            nowMillis = nowBeforeFajr
        )

        // All 10 alerts for Dec 14 + all 10 alerts for Dec 15 should have distinct requestCodes
        assertEquals(20, alerts.size)
        assertEquals(20, alerts.map { it.requestCode }.toSet().size)

        val dec14Alerts = alerts.filter { it.dateIso == "2026-12-14" }
        val asrStart = dec14Alerts.first {
            it.prayer == PrayerType.ASR && it.alertType == PrayerNotificationScheduler.ALERT_START
        }
        val asrEnding = dec14Alerts.first {
            it.prayer == PrayerType.ASR && it.alertType == PrayerNotificationScheduler.ALERT_ENDING_SOON
        }
        val ishaEnding = dec14Alerts.first {
            it.prayer == PrayerType.ISHA && it.alertType == PrayerNotificationScheduler.ALERT_ENDING_SOON
        }

        assertEquals(
            PrayerTimeUtils.epochMillisForDateAndTime("2026-12-14", "14:07", true),
            asrStart.triggerAtMillis
        )
        // Asr ends at Maghrib (15:53), so 20 min before is 15:33
        assertEquals(
            PrayerTimeUtils.epochMillisForDateAndTime("2026-12-14", "15:33", true),
            asrEnding.triggerAtMillis
        )
        // Isha ends at tomorrow's Fajr (2026-12-15 06:43), so 20 min before is 06:23
        assertEquals(
            PrayerTimeUtils.epochMillisForDateAndTime("2026-12-15", "06:23", true),
            ishaEnding.triggerAtMillis
        )
        assertEquals("3:33 PM", asrEnding.displayTriggerTime)
    }

    @Test
    fun endingTitleFormatsHonestRemainingMinutesAndSkipsExpired() {
        val fajrEnd812 = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "08:12", true)!!
        val at752 = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "07:52", true)!!
        val at805 = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "08:05", true)!!
        val at813 = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "08:13", true)!!

        assertEquals(
            "20 Minutes Left for Fajr",
            PrayerNotificationScheduler.formatEndingSoonTitle("Fajr", fajrEnd812, at752)
        )
        assertEquals(
            "7 Min Left for Fajr",
            PrayerNotificationScheduler.formatEndingSoonTitle("Fajr", fajrEnd812, at805)
        )
        assertEquals(
            null,
            PrayerNotificationScheduler.formatEndingSoonTitle("Fajr", fajrEnd812, at813)
        )
    }

    @Test
    fun dailySyncSchedulesNextMorningOccurrence() {
        val at0500 = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "05:00", true)!!
        val at0601 = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "06:01", true)!!
        val sync6amToday = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-16", "06:00", true)!!
        val sync6amTomorrow = PrayerTimeUtils.epochMillisForDateAndTime("2026-12-17", "06:00", true)!!

        assertEquals(
            sync6amToday,
            PrayerNotificationScheduler.computeNextDailySyncMillis(6 * 60, useBirminghamClock = true, nowMillis = at0500)
        )
        assertEquals(
            sync6amTomorrow,
            PrayerNotificationScheduler.computeNextDailySyncMillis(6 * 60, useBirminghamClock = true, nowMillis = at0601)
        )
    }

    @Test
    fun fcmPayloadParserParsesStartAndEndingAlertsWithEmbeddedTimetable() {
        val endingPayload = mapOf(
            "type" to "SALAH_ALERT",
            "dateIso" to "2026-12-14",
            "prayer" to "FAJR",
            "alertType" to "ENDING_SOON",
            "start24" to "06:42",
            "jamaat24" to "07:00",
            "end24" to "08:11",
            "endMillis" to "1797235860000",
            "endLabel" to "Sunrise",
            "sourceLabel" to "Birmingham Central Mosque",
            "fajrStart" to "06:42",
            "fajrJamaat" to "07:00",
            "sunrise" to "08:11",
            "dhuhrStart" to "12:07",
            "dhuhrJamaat" to "13:15",
            "asrStart" to "14:07",
            "asrJamaat" to "14:45",
            "maghribStart" to "15:53",
            "maghribJamaat" to "15:56",
            "ishaStart" to "17:33",
            "ishaJamaat" to "19:15",
            "hijriDate" to "5 Rajab 1448 AH"
        )

        val parsed = FcmSalahPayloadParser.parse(endingPayload)
        assertNotNull(parsed)
        assertEquals("2026-12-14", parsed!!.dateIso)
        assertEquals(PrayerType.FAJR, parsed.prayer)
        assertEquals(PrayerNotificationScheduler.ALERT_ENDING_SOON, parsed.alertType)
        assertEquals("08:11", parsed.end24)
        assertEquals(1797235860000L, parsed.endMillis)
        assertEquals("Sunrise", parsed.endLabel)
        assertNotNull(parsed.embeddedTimetable)
        assertEquals("19:15", parsed.embeddedTimetable!!.ishaJamaat)
        assertEquals("5 Rajab 1448 AH", parsed.embeddedTimetable!!.hijriDate)

        // Start alert without embedded timetable still parses cleanly
        val startPayload = mapOf(
            "type" to "SALAH_ALERT",
            "dateIso" to "2026-12-14",
            "prayer" to "MAGHRIB",
            "alertType" to "START",
            "start24" to "15:53",
            "jamaat24" to "15:56"
        )
        val parsedStart = FcmSalahPayloadParser.parse(startPayload)
        assertNotNull(parsedStart)
        assertEquals(PrayerType.MAGHRIB, parsedStart!!.prayer)
        assertEquals(PrayerNotificationScheduler.ALERT_START, parsedStart.alertType)
        assertNull(parsedStart.embeddedTimetable)
    }

    @Test
    fun fcmPayloadParserRejectsMalformedOrUnknownPayloads() {
        assertNull(FcmSalahPayloadParser.parse(emptyMap()))
        assertNull(
            FcmSalahPayloadParser.parse(
                mapOf(
                    "type" to "OTHER_PUSH",
                    "dateIso" to "2026-12-14",
                    "prayer" to "FAJR",
                    "alertType" to "START"
                )
            )
        )
        assertNull(
            FcmSalahPayloadParser.parse(
                mapOf(
                    "type" to "SALAH_ALERT",
                    "dateIso" to "14-12-2026",
                    "prayer" to "FAJR",
                    "alertType" to "START"
                )
            )
        )
        assertNull(
            FcmSalahPayloadParser.parse(
                mapOf(
                    "type" to "SALAH_ALERT",
                    "dateIso" to "2026-12-14",
                    "prayer" to "FAJR",
                    "alertType" to "UNKNOWN_TYPE"
                )
            )
        )
    }

    @Test
    fun jsonBackupRoundTripRestoresPreferencesCompletionsAndQada() {
        val prefs = UserPreferences(
            isDarkMode = true,
            use24HourFormat = true,
            useBirminghamClock = false,
            notifyPrayerStart = true,
            notifyEndingSoon = false,
            dailySyncMinutes = 6 * 60
        )
        val completions = listOf(
            PrayerCompletionEntity("2026-12-14", "FAJR", isPrayed = true, isJamaat = true, updatedAtMillis = 123456L)
        )
        val qada = listOf(
            QadaEntryEntity(7L, "ASR", "2026-12-10", "Hospital shift", isCompleted = false, createdAtMillis = 111111L)
        )
        val logs = listOf(
            QadaActivityLogEntity(9L, 7L, "ASR", "2026-12-10", "Hospital shift", "ADDED", 111111L)
        )

        val json = DataExporter.buildJsonBackup(prefs, completions, qada, logs, exportedAtMillis = 999999L)
        val restored = DataExporter.parseJsonBackup(json)

        assertNotNull(restored.preferences)
        assertTrue(restored.preferences!!.isDarkMode)
        assertTrue(restored.preferences!!.use24HourFormat)
        assertFalse(restored.preferences!!.notifyEndingSoon)
        assertEquals(6 * 60, restored.preferences!!.dailySyncMinutes)

        assertEquals(1, restored.completions.size)
        assertEquals("FAJR", restored.completions[0].prayerName)
        assertTrue(restored.completions[0].isJamaat)

        assertEquals(1, restored.qadaEntries.size)
        assertEquals("Hospital shift", restored.qadaEntries[0].reason)
        assertEquals(7L, restored.qadaEntries[0].id)

        assertEquals(1, restored.qadaLogs.size)
        assertEquals(7L, restored.qadaLogs[0].qadaEntryId)
    }
}


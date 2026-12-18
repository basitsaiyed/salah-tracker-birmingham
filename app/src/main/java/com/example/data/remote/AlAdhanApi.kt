package com.example.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class AlAdhanResponse(
    val code: Int = 0,
    val status: String = "",
    val data: AlAdhanData? = null
)

@JsonClass(generateAdapter = true)
data class AlAdhanData(
    val timings: AlAdhanTimings? = null,
    val date: AlAdhanDate? = null
)

@JsonClass(generateAdapter = true)
data class AlAdhanTimings(
    val Fajr: String = "",
    val Sunrise: String = "",
    val Dhuhr: String = "",
    val Asr: String = "",
    val Maghrib: String = "",
    val Isha: String = ""
)

@JsonClass(generateAdapter = true)
data class AlAdhanDate(
    val hijri: AlAdhanHijri? = null
)

@JsonClass(generateAdapter = true)
data class AlAdhanHijri(
    val day: String = "",
    val year: String = "",
    val month: AlAdhanHijriMonth? = null
)

@JsonClass(generateAdapter = true)
data class AlAdhanHijriMonth(
    val en: String = ""
)

interface AlAdhanApi {
    @GET("v1/timings/{date}")
    suspend fun getTimingsByCoordinates(
        @Path("date") ddMmYyyy: String,
        @Query("latitude") latitude: Double = 52.4735,
        @Query("longitude") longitude: Double = -1.8944,
        @Query("method") method: Int = 2,
        @Query("school") school: Int = 1,
        @Query("timezonestring") timezone: String = "Europe/London"
    ): AlAdhanResponse

    @GET("v1/timingsByCity/{date}")
    suspend fun getTimingsByCity(
        @Path("date") ddMmYyyy: String,
        @Query("city") city: String = "Birmingham",
        @Query("country") country: String = "United Kingdom",
        @Query("method") method: Int = 2,
        @Query("school") school: Int = 1
    ): AlAdhanResponse
}

package com.example

import android.app.Application
import com.example.data.local.MonthlyImageTimetableStore
import com.example.data.local.SalahDatabase
import com.example.data.local.UserPreferencesRepository
import com.example.data.remote.AlAdhanApi
import com.example.data.remote.TimetableScraper
import com.example.data.repository.PrayerTrackerRepository
import com.example.data.repository.TimetableRepository
import com.example.notifications.FcmPushManager
import com.example.notifications.PrayerNotificationHelper
import com.example.notifications.PrayerNotificationScheduler
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

class SalahTrackerApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: SalahDatabase
        private set

    lateinit var userPreferencesRepository: UserPreferencesRepository
        private set

    lateinit var monthlyImageTimetableStore: MonthlyImageTimetableStore
        private set

    lateinit var timetableRepository: TimetableRepository
        private set

    lateinit var trackerRepository: PrayerTrackerRepository
        private set

    lateinit var notificationScheduler: PrayerNotificationScheduler
        private set

    lateinit var fcmPushManager: FcmPushManager
        private set

    override fun onCreate() {
        super.onCreate()

        PrayerNotificationHelper.createChannels(this)

        database = SalahDatabase.getInstance(this)
        userPreferencesRepository = UserPreferencesRepository(this)
        notificationScheduler = PrayerNotificationScheduler(this)
        fcmPushManager = FcmPushManager(this)

        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor(logging)
            .build()

        val moshi = Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()

        monthlyImageTimetableStore = MonthlyImageTimetableStore(this, moshi)

        val alAdhanApi = Retrofit.Builder()
            .baseUrl("https://api.aladhan.com/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(AlAdhanApi::class.java)

        val scraper = TimetableScraper(okHttpClient = okHttpClient, alAdhanApi = alAdhanApi)
        timetableRepository = TimetableRepository(
            timetableDao = database.timetableDao(),
            scraper = scraper,
            monthlyImageStore = monthlyImageTimetableStore,
            preferencesRepository = userPreferencesRepository
        )
        trackerRepository = PrayerTrackerRepository(
            database = database,
            completionDao = database.prayerCompletionDao(),
            qadaDao = database.qadaDao()
        )

        appScope.launch {
            runCatching {
                val prefs = userPreferencesRepository.preferencesFlow.first()
                fcmPushManager.syncPreferencesAndToken(prefs)
            }
        }
    }
}

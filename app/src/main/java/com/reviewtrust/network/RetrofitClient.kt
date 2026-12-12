package com.reviewtrust.network

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Provides Retrofit clients for:
 * 1. Optional custom LAN/hotspot demo server (e.g. http://192.168.x.x:8765/)
 * 2. Local USB-tunnelled backend (adb reverse tcp:8000 tcp:8765 -> http://127.0.0.1:8000/)
 * 3. Hosted Render cloud backend (https://reviewtrust.onrender.com/)
 */
object RetrofitClient {

    private const val PREFS_NAME = "reviewtrust_prefs"
    private const val KEY_CUSTOM_SERVER = "custom_server"
    private const val LOCAL_BASE_URL = "http://127.0.0.1:8000/"
    private const val CLOUD_BASE_URL = "https://reviewtrust.onrender.com/"

    @Volatile
    var customBaseUrl: String? = null
        private set

    fun normalizeServerUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
    }

    fun setCustomServer(raw: String?, context: Context? = null) {
        val trimmed = raw?.trim().orEmpty()
        customBaseUrl = normalizeServerUrl(trimmed)
        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_CUSTOM_SERVER, trimmed)
            ?.apply()
    }

    fun loadCustomServer(context: Context): String {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_SERVER, "")
            .orEmpty()
        setCustomServer(saved)
        return saved
    }

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
    }

    private val localHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .connectTimeout(2, TimeUnit.SECONDS)   // fail fast if laptop backend is not connected
        .readTimeout(180, TimeUnit.SECONDS)    // allow deep analysis on large product pages
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val cloudHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .connectTimeout(120, TimeUnit.SECONDS) // allow Render cold start
        .readTimeout(180, TimeUnit.SECONDS)    // deep analysis scraping + LIME time
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun buildCustomInstance(baseUrl: String): ApiService {
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(localHttpClient.newBuilder().connectTimeout(5, TimeUnit.SECONDS).build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }

    val localInstance: ApiService by lazy {
        Retrofit.Builder()
            .baseUrl(LOCAL_BASE_URL)
            .client(localHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }

    val cloudInstance: ApiService by lazy {
        Retrofit.Builder()
            .baseUrl(CLOUD_BASE_URL)
            .client(cloudHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }

    val instance: ApiService
        get() = cloudInstance
}

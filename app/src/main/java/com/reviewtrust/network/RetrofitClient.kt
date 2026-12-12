package com.reviewtrust.network

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Provides Retrofit clients for both the local USB-tunnelled backend
 * (adb reverse tcp:8000 tcp:8000 -> http://127.0.0.1:8000/)
 * and the hosted Render cloud backend (https://reviewtrust.onrender.com/).
 */
object RetrofitClient {

    private const val LOCAL_BASE_URL = "http://127.0.0.1:8000/"
    private const val CLOUD_BASE_URL = "https://reviewtrust.onrender.com/"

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

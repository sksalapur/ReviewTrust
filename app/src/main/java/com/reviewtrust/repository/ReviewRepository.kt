package com.reviewtrust.repository

import android.util.Log
import com.reviewtrust.models.AnalysisRequest
import com.reviewtrust.models.AnalysisResponse
import com.reviewtrust.network.ApiService
import com.reviewtrust.network.RetrofitClient
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

/**
 * Repository that mediates between the network layer and the UI.
 * Tries the local laptop backend first (if active via adb reverse / LAN) and
 * falls back automatically to the hosted Render backend.
 */
class ReviewRepository {

    companion object {
        private const val TAG = "ReviewRepository"
    }

    private val localApi: ApiService = RetrofitClient.localInstance
    private val cloudApi: ApiService = RetrofitClient.cloudInstance

    private fun parseErrorDetail(rawBody: String?, code: Int): String {
        val raw = rawBody?.trim().orEmpty()
        val detail = try {
            if (raw.startsWith("{")) {
                JSONObject(raw).optString("detail").ifBlank { raw }
            } else {
                raw
            }
        } catch (_: Exception) {
            raw
        }.ifBlank { "Unknown server error" }

        return when (code) {
            429 -> "Rate limited (429): $detail"
            422 -> detail
            else -> "Server error $code: $detail"
        }
    }

    private suspend fun executeOn(
        service: ApiService,
        label: String,
        request: AnalysisRequest
    ): Result<AnalysisResponse> {
        Log.d(TAG, "[$label] sending request for ${request.productUrl} (mode=${request.analysisMode})")
        val response = service.analyzeProduct(request)
        return if (response.isSuccessful) {
            val body = response.body()
            if (body != null) {
                Log.i(TAG, "[$label] success — trust_score=${body.trustScore}, reviews=${body.totalReviews}")
                Result.success(body)
            } else {
                Log.w(TAG, "[$label] response body is null")
                Result.failure(Exception("Empty response from server"))
            }
        } else {
            val errorMsg = response.errorBody()?.string()
            Log.e(TAG, "[$label] HTTP ${response.code()} — $errorMsg")
            val parsed = parseErrorDetail(errorMsg, response.code())
            Result.failure(HttpStatusException(response.code(), parsed))
        }
    }

    private class HttpStatusException(val code: Int, message: String) : Exception(message)

    /**
     * Sends a product URL to the backend for fake-review analysis.
     */
    suspend fun analyzeProduct(productUrl: String, analysisMode: String = "normal"): Result<AnalysisResponse> {
        val request = AnalysisRequest(productUrl, analysisMode)

        // 1. Try local laptop backend first when USB-tethered with `adb reverse tcp:8000 tcp:8000`
        val localError: Throwable? = try {
            val localResult = executeOn(localApi, "Local", request)
            if (localResult.isSuccess) return localResult
            val err = localResult.exceptionOrNull()
            // Fall back to Render if local hit rate-limit (429) or gateway/server error (5xx)
            if (err is HttpStatusException && err.code != 429 && err.code < 500) {
                return localResult
            }
            Log.w(TAG, "[Local] non-fatal HTTP error (${err?.message}), trying Render fallback")
            err
        } catch (e: IOException) {
            val isUnreachable = e is ConnectException ||
                (e is SocketTimeoutException && !(e.message ?: "").contains("read", ignoreCase = true)) ||
                (e.message ?: "").contains("failed to connect", ignoreCase = true)
            if (!isUnreachable) {
                Log.e(TAG, "[Local] I/O failure during analysis", e)
                return Result.failure(e)
            }
            Log.d(TAG, "[Local] not running (${e.message}), using Render backend")
            null
        } catch (e: Exception) {
            Log.w(TAG, "[Local] unexpected failure (${e.message}), trying Render backend")
            null
        }

        // 2. Fallback / primary cloud backend on Render
        return try {
            val cloudResult = executeOn(cloudApi, "Render", request)
            if (cloudResult.isFailure && localError != null) {
                // Keep the clearest message if both failed
                val cloudMsg = cloudResult.exceptionOrNull()?.message.orEmpty()
                if (cloudMsg.isBlank()) Result.failure(localError) else cloudResult
            } else {
                cloudResult
            }
        } catch (e: Exception) {
            Log.e(TAG, "[Render] network failure", e)
            Result.failure(e)
        }
    }
}

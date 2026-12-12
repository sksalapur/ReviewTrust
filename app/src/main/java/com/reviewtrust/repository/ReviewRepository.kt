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

    sealed class ConnectionStatus {
        data class Connected(val source: String, val detail: String) : ConnectionStatus()
        data class Failed(val reason: String) : ConnectionStatus()
    }

    /**
     * Checks live /health against custom demo server (if entered), else USB local -> Render.
     */
    suspend fun checkConnection(customInput: String?): ConnectionStatus {
        val customUrl = RetrofitClient.normalizeServerUrl(customInput)
        if (!customUrl.isNullOrBlank()) {
            return try {
                val resp = RetrofitClient.buildCustomInstance(customUrl).healthCheck()
                if (resp.isSuccessful) {
                    ConnectionStatus.Connected("Demo Laptop", customUrl.removeSuffix("/"))
                } else {
                    ConnectionStatus.Failed("Server returned HTTP ${resp.code()} at $customUrl — Render fallback ready")
                }
            } catch (e: Exception) {
                ConnectionStatus.Failed("Not reachable at ${customUrl.removeSuffix("/")} (${e.javaClass.simpleName}) — Render/USB fallback active")
            }
        }

        // Check USB local first (fast 2s connect timeout)
        try {
            val localResp = localApi.healthCheck()
            if (localResp.isSuccessful) {
                return ConnectionStatus.Connected("Local Laptop (USB)", "127.0.0.1:8000")
            }
        } catch (_: Exception) {
            // Try Render next
        }

        return try {
            val cloudResp = cloudApi.healthCheck()
            if (cloudResp.isSuccessful) {
                ConnectionStatus.Connected("Render Cloud", "reviewtrust.onrender.com")
            } else {
                ConnectionStatus.Failed("Render returned HTTP ${cloudResp.code()}")
            }
        } catch (e: Exception) {
            ConnectionStatus.Failed("Cannot reach Local USB or Render (${e.javaClass.simpleName})")
        }
    }

    /**
     * Sends a product URL to the backend for fake-review analysis.
     * Cascades Custom Demo Server -> Local USB Tunnel -> Render Cloud on any failure.
     */
    suspend fun analyzeProduct(productUrl: String, analysisMode: String = "normal"): Result<AnalysisResponse> {
        val request = AnalysisRequest(productUrl, analysisMode)
        var lastNonFatalError: Throwable? = null

        // 0. Optional custom demo backend URL (e.g. friend's laptop LAN IP:8765)
        val customUrl = RetrofitClient.customBaseUrl
        if (!customUrl.isNullOrBlank()) {
            try {
                val customApi = RetrofitClient.buildCustomInstance(customUrl)
                val customResult = executeOn(customApi, "Custom($customUrl)", request)
                if (customResult.isSuccess) return customResult
                lastNonFatalError = customResult.exceptionOrNull()
                Log.w(TAG, "[Custom] failed (${lastNonFatalError?.message}), trying USB/Render fallback")
            } catch (e: Exception) {
                Log.w(TAG, "[Custom] unreachable ($customUrl: ${e.message}), trying USB/Render fallback")
            }
        }

        // 1. Local USB-tunnelled backend (`adb reverse tcp:8000 tcp:8765`)
        try {
            val localResult = executeOn(localApi, "Local", request)
            if (localResult.isSuccess) return localResult
            lastNonFatalError = localResult.exceptionOrNull()
            Log.w(TAG, "[Local] returned error (${lastNonFatalError?.message}), falling back to Render")
        } catch (e: Exception) {
            Log.w(TAG, "[Local] failed/unreachable (${e.message}), falling back to Render")
        }

        // 2. Hosted Render cloud backend (always reachable if local/custom fails)
        return try {
            val cloudResult = executeOn(cloudApi, "Render", request)
            if (cloudResult.isFailure && lastNonFatalError != null) {
                val cloudMsg = cloudResult.exceptionOrNull()?.message.orEmpty()
                if (cloudMsg.isBlank()) Result.failure(lastNonFatalError) else cloudResult
            } else {
                cloudResult
            }
        } catch (e: Exception) {
            Log.e(TAG, "[Render] network failure", e)
            Result.failure(lastNonFatalError ?: e)
        }
    }
}

package com.reviewtrust.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reviewtrust.models.AnalysisResponse
import com.reviewtrust.network.RetrofitClient
import com.reviewtrust.repository.ReviewRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * UI state representation for the Home / Analysis screen.
 */
sealed class AnalysisUiState {
    /** App opened normally — no URL shared yet. */
    data object Idle : AnalysisUiState()

    /** A URL was received but analysis has not started yet. */
    data class UrlReceived(val url: String) : AnalysisUiState()

    /** API call in progress. */
    data class Loading(val url: String, val isDeep: Boolean = false) : AnalysisUiState()

    /** Analysis completed successfully. */
    data class Success(val url: String, val result: AnalysisResponse) : AnalysisUiState()

    /** An error occurred during the API call. */
    data class Error(val url: String, val message: String) : AnalysisUiState()
}

sealed class ConnectionUiState {
    data object Idle : ConnectionUiState()
    data object Checking : ConnectionUiState()
    data class Connected(val source: String, val detail: String) : ConnectionUiState()
    data class Failed(val message: String) : ConnectionUiState()
}

class ReviewViewModel : ViewModel() {

    companion object {
        private const val TAG = "ReviewViewModel"
        private val URL_REGEX = Regex(
            """https?://[\w\-._~:/?#\[\]@!$&'()*+,;=%]+""",
            RegexOption.IGNORE_CASE
        )
    }

    private val repository = ReviewRepository()
    private var lastMode: String = "normal"

    private val _uiState = MutableStateFlow<AnalysisUiState>(AnalysisUiState.Idle)
    val uiState: StateFlow<AnalysisUiState> = _uiState.asStateFlow()

    private val _customServer = MutableStateFlow(RetrofitClient.customBaseUrl ?: "")
    val customServer: StateFlow<String> = _customServer.asStateFlow()

    private val _connectionState = MutableStateFlow<ConnectionUiState>(ConnectionUiState.Idle)
    val connectionState: StateFlow<ConnectionUiState> = _connectionState.asStateFlow()

    init {
        testServerConnection()
    }

    fun updateCustomServer(raw: String, context: android.content.Context? = null) {
        _customServer.value = raw
        RetrofitClient.setCustomServer(raw, context)
        if (_connectionState.value !is ConnectionUiState.Checking) {
            _connectionState.value = ConnectionUiState.Idle
        }
    }

    fun clearCustomServer(context: android.content.Context? = null) {
        updateCustomServer("", context)
        testServerConnection()
    }

    fun testServerConnection() {
        val target = _customServer.value
        _connectionState.value = ConnectionUiState.Checking
        viewModelScope.launch {
            when (val res = repository.checkConnection(target)) {
                is ReviewRepository.ConnectionStatus.Connected -> {
                    _connectionState.value = ConnectionUiState.Connected(res.source, res.detail)
                }
                is ReviewRepository.ConnectionStatus.Failed -> {
                    _connectionState.value = ConnectionUiState.Failed(res.reason)
                }
            }
        }
    }

    /**
     * Extracts and analyzes a product URL pasted manually into the UI.
     */
    fun analyzeManualUrl(rawInput: String) {
        val trimmed = rawInput.trim()
        val extracted = URL_REGEX.find(trimmed)?.value
        if (extracted != null) {
            onUrlReceived(extracted)
        } else if (trimmed.isNotEmpty()) {
            _uiState.value = AnalysisUiState.Error(
                trimmed,
                "Please enter a valid http/https product link from Flipkart, Amazon, Nykaa, Myntra, or Meesho."
            )
        }
    }

    /**
     * Return to the idle screen so another product URL can be pasted or shared.
     */
    fun resetToIdle() {
        _uiState.value = AnalysisUiState.Idle
    }

    /**
     * Called when a product URL is received from Share Intent or manual entry.
     * Triggers the backend analysis automatically.
     */
    fun onUrlReceived(url: String) {
        Log.d(TAG, "onUrlReceived: $url")
        lastMode = "normal"
        _uiState.value = AnalysisUiState.Loading(url)
        analyzeProduct(url, "normal")
    }

    /**
     * Run deep analysis on the current URL.
     */
    fun deepAnalysis() {
        val current = _uiState.value
        val url = when (current) {
            is AnalysisUiState.Success -> current.url
            is AnalysisUiState.Error -> current.url
            else -> return
        }
        Log.d(TAG, "deepAnalysis: re-analyzing $url in deep mode")
        lastMode = "deep"
        _uiState.value = AnalysisUiState.Loading(url, isDeep = true)
        analyzeProduct(url, "deep")
    }

    /**
     * Retry analysis for the last URL in the same mode that failed.
     */
    fun retry() {
        val current = _uiState.value
        if (current is AnalysisUiState.Error) {
            Log.d(TAG, "retry: re-analyzing ${current.url} in mode=$lastMode")
            _uiState.value = AnalysisUiState.Loading(current.url, isDeep = (lastMode == "deep"))
            analyzeProduct(current.url, lastMode)
        }
    }

    private fun analyzeProduct(url: String, mode: String = "normal") {
        lastMode = mode
        viewModelScope.launch {
            val result = repository.analyzeProduct(url, mode)
            result.fold(
                onSuccess = { response ->
                    Log.i(TAG, "analyzeProduct: success — trustScore=${response.trustScore}")
                    _uiState.value = AnalysisUiState.Success(url, response)
                },
                onFailure = { throwable ->
                    val msg = throwable.message ?: "Unknown error occurred"
                    Log.e(TAG, "analyzeProduct: failure — $msg", throwable)
                    _uiState.value = AnalysisUiState.Error(url, msg)
                }
            )
        }
    }
}

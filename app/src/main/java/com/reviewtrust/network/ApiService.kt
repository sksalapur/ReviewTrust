package com.reviewtrust.network

import com.reviewtrust.models.AnalysisRequest
import com.reviewtrust.models.AnalysisResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

/**
 * Retrofit API service interface for the ReviewTrust backend.
 */
interface ApiService {

    @GET("health")
    suspend fun healthCheck(): Response<Map<String, Any>>

    @POST("analyze")
    suspend fun analyzeProduct(@Body request: AnalysisRequest): Response<AnalysisResponse>
}

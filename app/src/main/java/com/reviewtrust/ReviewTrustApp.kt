package com.reviewtrust

import android.app.Application
import com.reviewtrust.network.RetrofitClient

/**
 * Application class for ReviewTrust AI.
 */
class ReviewTrustApp : Application() {

    override fun onCreate() {
        super.onCreate()
        RetrofitClient.loadCustomServer(this)
    }
}

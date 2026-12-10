package com.motionsalt.upscaler

import android.app.Application
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionRepository

class MsuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SessionRepository.init(this)
        ColabHostManager.init(this)
    }
}

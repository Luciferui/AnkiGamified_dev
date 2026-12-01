package com.example.ankigamified

import android.app.Application
import androidx.work.Configuration
import com.example.ankigamified.data.sync.DeltaSyncRepository

class AnkiGamifiedApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        DeltaSyncRepository.scheduleAutomatic(this)
    }
}

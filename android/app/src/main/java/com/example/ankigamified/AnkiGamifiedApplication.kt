package com.example.ankigamified

import android.app.Application
import androidx.work.Configuration
import com.example.ankigamified.data.sync.DeltaSyncRepository
import com.example.ankigamified.data.AppRepository

class AnkiGamifiedApplication : Application(), Configuration.Provider {
    val repository: AppRepository by lazy { AppRepository.create(this) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        DeltaSyncRepository.scheduleAutomatic(this)
    }
}

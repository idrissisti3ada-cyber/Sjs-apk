package com.example

import android.app.Application
import com.example.data.AppPreferencesRepository
import com.example.engine.CaptureCoordinator
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CodesV2Application : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var preferences: AppPreferencesRepository
        private set

    lateinit var captureCoordinator: CaptureCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferencesRepository(this)
        captureCoordinator = CaptureCoordinator(this, preferences)

        // Hydrate DataStore mirror immediately on process start (important when AccessibilityService
        // restarts the process after user closes app from RAM)
        appScope.launch {
            runCatching { preferences.getLicenseSnapshot() }
            runCatching { preferences.getSettingsSnapshot() }
            // Pre-warm ML Kit Latin recognizer for zero-lag instant Screen OCR
            runCatching { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
        }
    }
}

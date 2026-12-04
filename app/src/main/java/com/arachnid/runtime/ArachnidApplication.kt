package com.arachnid.runtime

import android.app.Application
import android.util.Log
import com.arachnid.runtime.nativebridge.NativeBridge

/**
 * Application entry point. It records the native library state as early as
 * possible so a load failure is visible in diagnostics even if the UI never
 * reaches a screen that uses the native layer.
 */
class ArachnidApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        if (NativeBridge.isLoaded) {
            Log.i(TAG, "native core loaded: ${NativeBridge.version()}")
        } else {
            Log.e(TAG, "native core failed to load: ${NativeBridge.loadFailure}")
        }
    }

    private companion object {
        const val TAG = "Arachnid"
    }
}

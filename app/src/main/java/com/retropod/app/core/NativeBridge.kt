package com.retropod.app.core

import android.content.Context

/**
 * Loads libmusic_core.so through the JVM and hands the application Context to the Rust side.
 * UniFFI/JNA opens the library with dlopen, which never runs JNI_OnLoad, so cpal/Oboe would
 * otherwise have no Context to query AudioManager with.
 */
object NativeBridge {
    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            System.loadLibrary("music_core")
            initAndroidContext(context.applicationContext)
            initialized = true
        }
    }

    @JvmStatic
    external fun initAndroidContext(context: Context)
}

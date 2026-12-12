/*
 * YAWS fullscreen resize choice
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * Remembers the fullscreen picture mode (Fit / Zoom / Stretch) the viewer picked with the resize
 * button or a pinch, so the next fullscreen video opens the same way.
 */
package io.github.aedev.flow.player.yaws

import android.content.Context

object YawsResizePref {
    private const val PREFS = "yaws_prefs"
    private const val KEY = "fullscreen_resize_mode"

    @Volatile private var appContext: Context? = null

    /** The saved mode (0 fit, 1 stretch, 2 zoom), or null when the viewer never picked one. */
    @Volatile var saved: Int? = null
        private set

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        runCatching {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.contains(KEY)) saved = prefs.getInt(KEY, 0).takeIf { it in 0..2 }
        }
    }

    fun save(mode: Int) {
        if (mode !in 0..2) return
        saved = mode
        runCatching {
            appContext
                ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()
                ?.putInt(KEY, mode)
                ?.apply()
        }
    }
}

/*
 * YAWS crash guard
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * YAWS-added features (AI dubbing, Trending, Colour Boost / HDR, resize) must never take the app
 * down: a failure is logged and shown as a short toast instead.
 */
package io.github.aedev.flow.player.yaws

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineExceptionHandler

object YawsSafe {
    private const val TAG = "YawsSafe"
    private val main = Handler(Looper.getMainLooper())

    @Volatile var appContext: Context? = null

    fun toast(message: String) {
        val context = appContext ?: return
        main.post { runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() } }
    }

    /** For a YAWS coroutine scope: logs and toasts instead of crashing the app. */
    fun handler(feature: String): CoroutineExceptionHandler =
        CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "$feature failed", t)
            toast("$feature stopped: ${t.message ?: t.javaClass.simpleName}".take(120))
        }

    /** Runs [block]; on failure logs, toasts and returns null. */
    inline fun <T> run(
        feature: String,
        block: () -> T,
    ): T? =
        try {
            block()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.e("YawsSafe", "$feature failed", t)
            toast("$feature failed: ${t.message ?: t.javaClass.simpleName}".take(120))
            null
        }
}

/*
 * YAWS Colour Boost and HDR
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * Two picture toggles for the video player, applied with Media3 video effects on the GPU:
 *  - Colour Boost: more saturation and a little more contrast (vivid look).
 *  - HDR: a simulated HDR tone curve from a 3D colour LUT: lifted shadows, a gentle S-curve for
 *    punch, rolled-off highlights, a touch of brightness and vibrance. When the video already
 *    plays as real HDR (HDR10 / HLG on an HDR screen), YAWS leaves the picture untouched, since
 *    Flow already prefers real HDR streams on HDR displays.
 *
 * Media3 sets the effect pipeline up when the player is prepared, so the first time a toggle is
 * switched on during playback YAWS re-prepares the player at the same position (a short rebuffer).
 * Both settings are remembered and applied before the next video starts.
 */
package io.github.aedev.flow.player.yaws

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SingleColorLut
import androidx.media3.exoplayer.ExoPlayer
import io.github.aedev.flow.player.EnhancedPlayerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import kotlin.math.pow

@OptIn(UnstableApi::class)
object YawsVideoFx {
    private const val TAG = "YawsVideoFx"
    private const val PREFS = "yaws_prefs"
    private const val KEY_BOOST = "colour_boost"
    private const val KEY_HDR = "simulated_hdr"
    private const val KEY_BOOST_LEVEL = "colour_boost_level"
    private const val DEFAULT_BOOST_LEVEL = 0.4f
    private const val APPLY_DEBOUNCE_MS = 150L
    private const val LUT_SIZE = 48

    private val _colourBoost = MutableStateFlow(false)
    val colourBoost: StateFlow<Boolean> = _colourBoost.asStateFlow()

    private val _hdr = MutableStateFlow(false)
    val hdr: StateFlow<Boolean> = _hdr.asStateFlow()

    /** Colour Boost intensity, 0..1 (0.5 is the v1 look). Saturation and contrast scale with it. */
    private val _boostLevel = MutableStateFlow(DEFAULT_BOOST_LEVEL)
    val boostLevel: StateFlow<Float> = _boostLevel.asStateFlow()

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val debouncedApply = Runnable { YawsSafe.run("Colour Boost") { apply() } }

    private var loaded = false

    /** The player whose effect pipeline was set up before it was prepared. */
    private var pipelinePlayer = WeakReference<ExoPlayer>(null)

    private var hdrLut: SingleColorLut? = null

    fun load(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _colourBoost.value = prefs.getBoolean(KEY_BOOST, false)
        _hdr.value = prefs.getBoolean(KEY_HDR, false)
        _boostLevel.value = prefs.getFloat(KEY_BOOST_LEVEL, DEFAULT_BOOST_LEVEL).coerceIn(0f, 1f)
        loaded = true
    }

    /** Called right after the player is built, before anything is prepared on it. */
    fun onPlayerCreated(
        context: Context,
        player: ExoPlayer,
    ) {
        load(context)
        YawsResizePref.init(context)
        if (YawsSafe.appContext == null) YawsSafe.appContext = context.applicationContext
        val effects = effects()
        if (effects.isEmpty()) return
        runCatching {
            player.setVideoEffects(effects)
            pipelinePlayer = WeakReference(player)
        }.onFailure { Log.w(TAG, "Could not set up video effects", it) }
    }

    fun setColourBoost(
        context: Context,
        enabled: Boolean,
    ): String? {
        load(context)
        _colourBoost.value = enabled
        save(context)
        return apply()
    }

    fun setHdr(
        context: Context,
        enabled: Boolean,
    ): String? {
        load(context)
        _hdr.value = enabled
        save(context)
        return apply()
    }

    /**
     * Sets the Colour Boost intensity while the slider moves. The picture is updated through the
     * existing effect pipeline (no re-prepare), at most once every ~150 ms; [persist] saves it.
     */
    fun setBoostLevel(
        context: Context,
        level: Float,
        persist: Boolean = false,
    ) {
        load(context)
        _boostLevel.value = level.coerceIn(0f, 1f)
        if (persist) save(context)
        if (!_colourBoost.value) return
        mainHandler.removeCallbacks(debouncedApply)
        if (pipelinePlayer.get() != null && pipelinePlayer.get() === EnhancedPlayerManager.getInstance().getPlayer()) {
            mainHandler.postDelayed(debouncedApply, APPLY_DEBOUNCE_MS)
        } else if (persist) {
            apply()
        }
    }

    private fun save(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BOOST, _colourBoost.value)
            .putBoolean(KEY_HDR, _hdr.value)
            .putFloat(KEY_BOOST_LEVEL, _boostLevel.value)
            .apply()
    }

    /** Whether the playing video is decoded as real HDR (PQ or HLG transfer). */
    fun isPlayingRealHdr(player: Player? = EnhancedPlayerManager.getInstance().getPlayer()): Boolean {
        val transfer = (player as? ExoPlayer)?.videoFormat?.colorInfo?.colorTransfer ?: return false
        return transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG
    }

    /**
     * Applies the current toggles to the playing player.
     * @return a short message for the viewer, or null.
     */
    fun apply(): String? {
        val player = EnhancedPlayerManager.getInstance().getPlayer() ?: return null
        val realHdr = isPlayingRealHdr(player)
        val effects = if (realHdr) emptyList() else effects()
        return try {
            if (pipelinePlayer.get() === player) {
                player.setVideoEffects(effects)
            } else if (effects.isNotEmpty()) {
                player.setVideoEffects(effects)
                pipelinePlayer = WeakReference(player)
                reprepare(player)
            }
            when {
                realHdr && (_hdr.value || _colourBoost.value) -> "This video is already playing in true HDR"
                else -> null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Applying video effects failed", t)
            "This device can't apply picture effects to this video"
        }
    }

    /**
     * Media3 builds the effect pipeline on prepare, so a running player is prepared again in place.
     * The track selection parameters (the viewer's chosen quality) are put back exactly, so the
     * re-prepare never drops to a lower stream. It runs at most once per player.
     */
    private fun reprepare(player: ExoPlayer) {
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) return
        val position = player.currentPosition
        val index = player.currentMediaItemIndex
        val playWhenReady = player.playWhenReady
        val trackParams = player.trackSelectionParameters
        player.stop()
        player.trackSelectionParameters = trackParams
        player.prepare()
        player.seekTo(index, position)
        player.playWhenReady = playWhenReady
    }

    /**
     * YAWS v2.1 quality fix. v2 chained HslAdjustment (RGB -> HSL -> RGB) and Contrast as separate
     * GPU passes, each rounding to an 8-bit texture, with a strong contrast that clipped highlights
     * and shadows: soft, banded pictures. Now saturation, contrast and brightness are folded into a
     * single colour matrix (one shader pass, one rounding, no resize: the output is the source
     * size), with gentler, capped strengths. HDR keeps its tone curve LUT (finer, 48 steps) and
     * shares that one matrix pass.
     */
    private fun effects(): List<Effect> {
        val list = mutableListOf<Effect>()
        var saturation = 1f
        var contrast = 1f
        var brightness = 0f
        if (_hdr.value) {
            hdrLut()?.let { list += it }
            brightness += 0.02f
        }
        if (_colourBoost.value) {
            val level = _boostLevel.value
            // Default 0.4: +24% saturation, +6% contrast. Full: +60% saturation, +14% contrast.
            saturation *= 1f + 0.6f * level
            contrast *= 1f + 0.14f * level
        }
        if (saturation != 1f || contrast != 1f || brightness != 0f) {
            list += YawsColorMatrix(saturation, contrast, brightness)
        }
        return list
    }

    /** Saturation (Rec. 709 luma kept), contrast around mid grey and brightness, as one RGB matrix. */
    private class YawsColorMatrix(
        saturation: Float,
        contrast: Float,
        brightness: Float,
    ) : RgbMatrix {
        private val matrix: FloatArray

        init {
            val lr = 0.2126f
            val lg = 0.7152f
            val lb = 0.0722f
            val s = saturation
            val k = contrast
            val inv = 1f - s
            // Row-major saturation matrix rows (out_r, out_g, out_b).
            val m =
                arrayOf(
                    floatArrayOf(inv * lr + s, inv * lg, inv * lb),
                    floatArrayOf(inv * lr, inv * lg + s, inv * lb),
                    floatArrayOf(inv * lr, inv * lg, inv * lb + s),
                )
            val t = 0.5f * (1f - k) + brightness
            // Column-major 4x4, translation in the last column (applied to RGBA with A = 1).
            matrix =
                floatArrayOf(
                    k * m[0][0], k * m[1][0], k * m[2][0], 0f,
                    k * m[0][1], k * m[1][1], k * m[2][1], 0f,
                    k * m[0][2], k * m[1][2], k * m[2][2], 0f,
                    t, t, t, 1f,
                )
        }

        override fun getMatrix(
            presentationTimeUs: Long,
            useHdr: Boolean,
        ): FloatArray = matrix
    }

    private fun hdrLut(): SingleColorLut? {
        hdrLut?.let { return it }
        return runCatching {
            val n = LUT_SIZE
            val cube = Array(n) { Array(n) { IntArray(n) } }
            for (r in 0 until n) {
                for (g in 0 until n) {
                    for (b in 0 until n) {
                        cube[r][g][b] = hdrColor(r / (n - 1f), g / (n - 1f), b / (n - 1f))
                    }
                }
            }
            SingleColorLut.createFromCube(cube)
        }.onFailure { Log.w(TAG, "HDR LUT failed", it) }
            .getOrNull()
            ?.also { hdrLut = it }
    }

    /** The simulated HDR look for one colour, as ARGB. */
    private fun hdrColor(
        r: Float,
        g: Float,
        b: Float,
    ): Int {
        fun tone(x: Float): Float {
            // Lift the shadows a little, add mid-tone punch with an S-curve, roll the highlights off.
            val lifted = x + 0.06f * (1f - x).pow(3) * x.pow(0.5f)
            val s = lifted * lifted * (3f - 2f * lifted)
            val mixed = lifted * 0.62f + s * 0.38f
            val rolled = if (mixed > 0.82f) 0.82f + (mixed - 0.82f) * 0.85f else mixed
            return rolled.coerceIn(0f, 1f)
        }
        var tr = tone(r)
        var tg = tone(g)
        var tb = tone(b)
        // Vibrance: lift the saturation of muted colours more than of already vivid ones.
        val luma = 0.2126f * tr + 0.7152f * tg + 0.0722f * tb
        val maxC = maxOf(tr, tg, tb)
        val minC = minOf(tr, tg, tb)
        val sat = if (maxC <= 0f) 0f else (maxC - minC) / maxC
        val boost = 1f + 0.22f * (1f - sat)
        tr = (luma + (tr - luma) * boost).coerceIn(0f, 1f)
        tg = (luma + (tg - luma) * boost).coerceIn(0f, 1f)
        tb = (luma + (tb - luma) * boost).coerceIn(0f, 1f)
        val ri = (tr * 255f + 0.5f).toInt()
        val gi = (tg * 255f + 0.5f).toInt()
        val bi = (tb * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}

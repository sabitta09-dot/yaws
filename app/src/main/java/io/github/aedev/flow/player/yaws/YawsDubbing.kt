/*
 * YAWS AI language (dubbing)
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * Plays a video "dubbed" into another language, for free, on the phone:
 *  1. Reads the video's captions (creator captions first, then YouTube's auto-generated ones).
 *  2. Gets them in the target language: a caption track already in that language, else YouTube's
 *     own caption translation (timedtext `tlang`), else a free translation endpoint line by line.
 *  3. Speaks each line at its timestamp with Android Text-to-Speech, using the most natural voice
 *     the phone has for that language (highest quality, network/neural voices preferred). The rate
 *     is adjusted so a line fits the time it has on screen.
 *  4. Ducks the original audio (to about a quarter) while a line is spoken, so the background
 *     music and effects keep playing underneath, and brings it back between lines.
 *
 * Optional "Pro voice": with the viewer's own ElevenLabs API key each line is synthesised by
 * ElevenLabs' multilingual model instead (better voices, uses the viewer's own quota). Never
 * required; the free path is the default.
 *
 * Videos without any captions cannot be dubbed this way; the viewer is told so.
 */
package io.github.aedev.flow.player.yaws

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import io.github.aedev.flow.data.transcript.TranscriptCue
import io.github.aedev.flow.data.transcript.VideoTranscript
import io.github.aedev.flow.data.transcript.transcriptFormatUrl
import io.github.aedev.flow.player.EnhancedPlayerManager
import io.github.aedev.flow.player.stream.ResolvedCaption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs

/** One dubbing language the picker offers. */
data class DubLanguage(
    val code: String,
    val name: String,
)

object YawsDubbing {
    private const val TAG = "YawsDubbing"
    private const val PREFS = "yaws_prefs"
    private const val KEY_LANG = "dub_language"
    private const val KEY_PRO_ENABLED = "dub_pro_enabled"
    private const val KEY_PRO_KEY = "dub_pro_elevenlabs_key"
    private const val KEY_PRO_VOICE = "dub_pro_elevenlabs_voice"

    /** How loud the original soundtrack plays under a spoken line. */
    private const val DUCKED_VOLUME = 0.25f

    /** Characters per second an average TTS voice reads at rate 1.0. */
    private const val CHARS_PER_SECOND = 14f
    private const val TICK_MS = 120L
    const val DEFAULT_PRO_VOICE = "EXAVITQu4vr4xnSDxMaL"

    val LANGUAGES =
        listOf(
            DubLanguage("hi", "Hindi"),
            DubLanguage("en", "English"),
            DubLanguage("or", "Odia"),
            DubLanguage("bn", "Bengali"),
            DubLanguage("ta", "Tamil"),
            DubLanguage("te", "Telugu"),
            DubLanguage("mr", "Marathi"),
            DubLanguage("gu", "Gujarati"),
            DubLanguage("kn", "Kannada"),
            DubLanguage("ml", "Malayalam"),
            DubLanguage("pa", "Punjabi"),
            DubLanguage("ur", "Urdu"),
            DubLanguage("es", "Spanish"),
            DubLanguage("fr", "French"),
            DubLanguage("de", "German"),
            DubLanguage("ar", "Arabic"),
            DubLanguage("ja", "Japanese"),
            DubLanguage("ko", "Korean"),
        )

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private val _language = MutableStateFlow("hi")
    val language: StateFlow<String> = _language.asStateFlow()

    // YAWS v2.1: a failure anywhere in dubbing shows a toast instead of crashing the app.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + YawsSafe.handler("AI Dub"))
    private val http =
        OkHttpClient
            .Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    private val json = Json { ignoreUnknownKeys = true }

    private var appContext: Context? = null
    private var tts: TextToSpeech? = null
    private var ttsLanguage: String? = null
    private var sessionJob: Job? = null
    private var prefetchJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    private var originalVolume = 1f
    private var speakingCount = 0
    private var restoreJob: Job? = null

    private var cues: List<TranscriptCue> = emptyList()
    private val translated = ConcurrentHashMap<Int, String>()
    private val proAudio = ConcurrentHashMap<Int, File>()
    private var needsTranslation = false
    private var sessionVideo: String? = null

    fun languageName(code: String): String = LANGUAGES.firstOrNull { it.code == code }?.name ?: Locale.forLanguageTag(code).displayLanguage

    fun load(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _language.value = prefs.getString(KEY_LANG, "hi") ?: "hi"
    }

    fun proEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_PRO_ENABLED, false)

    fun proKey(context: Context): String = prefs(context).getString(KEY_PRO_KEY, "").orEmpty()

    fun proVoice(context: Context): String = prefs(context).getString(KEY_PRO_VOICE, DEFAULT_PRO_VOICE).orEmpty().ifBlank { DEFAULT_PRO_VOICE }

    fun saveProSettings(
        context: Context,
        enabled: Boolean,
        key: String,
        voice: String,
    ) {
        prefs(context)
            .edit()
            .putBoolean(KEY_PRO_ENABLED, enabled)
            .putString(KEY_PRO_KEY, key.trim())
            .putString(KEY_PRO_VOICE, voice.trim())
            .apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Starts (or restarts) dubbing the playing video into [languageCode]. */
    fun start(
        context: Context,
        languageCode: String,
    ) {
        appContext = context.applicationContext
        _language.value = languageCode
        prefs(context).edit().putString(KEY_LANG, languageCode).apply()
        stopSession(keepActive = false)
        _active.value = true
        _status.value = "Preparing ${languageName(languageCode)} dub…"
        sessionJob = scope.launch { runSession(languageCode) }
    }

    fun stop() {
        stopSession(keepActive = false)
        _status.value = null
    }

    private fun stopSession(keepActive: Boolean) {
        sessionJob?.cancel()
        prefetchJob?.cancel()
        sessionJob = null
        prefetchJob = null
        tts?.stop()
        releaseMediaPlayer()
        restoreVolume(immediate = true)
        if (!keepActive) _active.value = false
    }

    private suspend fun runSession(languageCode: String) {
        val context = appContext ?: return
        val manager = EnhancedPlayerManager.getInstance()
        val player = manager.getPlayer()
        if (player == null) {
            fail("Start a video first, then pick a dub language")
            return
        }
        originalVolume = player.volume.takeIf { it > 0f } ?: 1f
        sessionVideo = player.currentMediaItem?.mediaId

        val captions = manager.yawsCaptionTracks().filter { it.url.startsWith("http") }
        if (captions.isEmpty()) {
            fail("No captions available for dubbing this video")
            return
        }
        val loadedCues = withContext(Dispatchers.IO) { loadCues(captions, languageCode) }
        if (loadedCues == null || loadedCues.first.isEmpty()) {
            fail("No captions available for dubbing this video")
            return
        }
        cues = loadedCues.first
        needsTranslation = loadedCues.second
        translated.clear()
        proAudio.clear()

        val usePro = proEnabled(context) && proKey(context).isNotBlank()
        if (!usePro) {
            val voiceOk = ensureTts(context, languageCode)
            if (!voiceOk) {
                fail(
                    "Your phone has no ${languageName(languageCode)} voice. Install it in Settings › Text-to-speech " +
                        "(Speech Services by Google), then try again",
                )
                return
            }
        }
        _status.value = "Dubbing in ${languageName(languageCode)}" + if (usePro) " (Pro voice)" else ""
        prefetchJob = scope.launch(Dispatchers.IO) { prefetch(languageCode, usePro) }
        playbackLoop(usePro)
    }

    private fun fail(message: String) {
        _status.value = message
        _active.value = false
        restoreVolume(immediate = true)
    }

    // region captions and translation

    /** @return the cues, and whether each still needs translating into the target language. */
    private fun loadCues(
        captions: List<ResolvedCaption>,
        target: String,
    ): Pair<List<TranscriptCue>, Boolean>? {
        fun lang(c: ResolvedCaption) = c.languageTag.substringBefore('-').lowercase()
        val untranslated = captions.filter { !it.isTranslated }
        val inTarget =
            captions.filter { lang(it) == target && !it.isAutoGenerated }.firstOrNull()
                ?: captions.firstOrNull { lang(it) == target }
        if (inTarget != null) {
            fetchCues(inTarget.url).takeIf { it.isNotEmpty() }?.let { return it to false }
        }
        val source =
            untranslated.firstOrNull { !it.isAutoGenerated && lang(it) == "en" }
                ?: untranslated.firstOrNull { !it.isAutoGenerated }
                ?: untranslated.firstOrNull { lang(it) == "en" }
                ?: untranslated.firstOrNull()
                ?: captions.first()
        // YouTube's own caption translation keeps the timing exact.
        val translatedUrl = withTlang(source.url, target)
        fetchCues(translatedUrl).takeIf { it.isNotEmpty() }?.let { return it to false }
        val original = fetchCues(source.url)
        if (original.isEmpty()) return null
        return original to (lang(source) != target)
    }

    private fun withTlang(
        url: String,
        target: String,
    ): String {
        val cleaned = url.replace(Regex("[&?]tlang=[^&]*"), "")
        val separator = if ('?' in cleaned) "&" else "?"
        return "$cleaned${separator}tlang=$target"
    }

    private fun fetchCues(url: String): List<TranscriptCue> =
        runCatching {
            http.newCall(Request.Builder().url(transcriptFormatUrl(url)).build()).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                VideoTranscript.parse(response.body.string())
            }
        }.onFailure { Log.w(TAG, "caption fetch failed: ${it.message}") }
            .getOrDefault(emptyList())
            .filter { it.text.isNotBlank() }

    /** Free Google Translate endpoint (no key). Returns null when it can't be reached. */
    private fun translate(
        text: String,
        target: String,
    ): String? =
        runCatching {
            val url =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$target&dt=t&q=" +
                    URLEncoder.encode(text, "UTF-8")
            http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val root = json.parseToJsonElement(response.body.string()).jsonArray
                (root[0] as JsonArray).joinToString("") { part -> part.jsonArray[0].jsonPrimitive.content }
            }
        }.onFailure { Log.w(TAG, "translate failed: ${it.message}") }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private suspend fun prefetch(
        target: String,
        usePro: Boolean,
    ) {
        val context = appContext ?: return
        var lastStart = -1
        while (scope.isActive) {
            val position = currentPositionOnMain()
            val start = cues.indexOfFirst { it.endMs >= position }.takeIf { it >= 0 } ?: break
            if (start != lastStart) lastStart = start
            val end = (start + 12).coerceAtMost(cues.size)
            var didWork = false
            for (i in start until end) {
                if (needsTranslation && translated[i] == null) {
                    translate(cues[i].text, target)?.let { translated[i] = it }
                    didWork = true
                }
                if (usePro && proAudio[i] == null) {
                    synthesizePro(context, textFor(i), i)?.let { proAudio[i] = it }
                    didWork = true
                }
            }
            if (!didWork) delay(700)
        }
    }

    private fun textFor(index: Int): String {
        val cue = cues[index]
        return if (needsTranslation) translated[index] ?: "" else cue.text
    }

    // endregion

    // region voices

    private suspend fun ensureTts(
        context: Context,
        languageCode: String,
    ): Boolean {
        val engine =
            tts ?: suspendCancellableCoroutine<TextToSpeech?> { cont ->
                var created: TextToSpeech? = null
                created =
                    TextToSpeech(context) { status ->
                        if (cont.isActive) cont.resume(if (status == TextToSpeech.SUCCESS) created else null)
                    }
            } ?: return false
        tts = engine
        engine.setAudioAttributes(
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(utteranceListener)
        if (ttsLanguage == languageCode) return true
        val locale = localeFor(languageCode)
        val best = bestVoice(engine, locale)
        val ok =
            if (best != null) {
                engine.setVoice(best) == TextToSpeech.SUCCESS
            } else {
                val result = engine.setLanguage(locale)
                result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        if (ok) ttsLanguage = languageCode
        return ok
    }

    private fun localeFor(code: String): Locale =
        when (code) {
            "hi", "or", "bn", "ta", "te", "mr", "gu", "kn", "ml", "pa" -> Locale(code, "IN")
            "ur" -> Locale("ur", "PK")
            "en" -> Locale("en", "IN")
            else -> Locale.forLanguageTag(code)
        }

    /** The most natural installed voice for [locale]: highest quality, network (neural) voices first. */
    private fun bestVoice(
        engine: TextToSpeech,
        locale: Locale,
    ): Voice? =
        runCatching { engine.voices }
            .getOrNull()
            .orEmpty()
            .filter { it.locale.language == locale.language }
            .filterNot { voice -> voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true }
            .sortedWith(
                compareByDescending<Voice> { it.quality }
                    .thenByDescending { it.locale.country == locale.country }
                    .thenByDescending { it.isNetworkConnectionRequired }
                    .thenBy { it.latency },
            ).firstOrNull()

    private val utteranceListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                scope.launch { duck() }
            }

            override fun onDone(utteranceId: String?) {
                scope.launch { lineFinished() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                scope.launch { lineFinished() }
            }

            override fun onStop(
                utteranceId: String?,
                interrupted: Boolean,
            ) {
                scope.launch { lineFinished() }
            }
        }

    /** Pro voice: one line from ElevenLabs' multilingual model, cached as an mp3 file. */
    private fun synthesizePro(
        context: Context,
        text: String,
        index: Int,
    ): File? {
        if (text.isBlank()) return null
        val key = proKey(context).takeIf { it.isNotBlank() } ?: return null
        val voice = proVoice(context)
        return runCatching {
            val body =
                """{"text":${kotlinx.serialization.json.JsonPrimitive(text)},"model_id":"eleven_multilingual_v2"}"""
                    .toRequestBody("application/json".toMediaType())
            val request =
                Request
                    .Builder()
                    .url("https://api.elevenlabs.io/v1/text-to-speech/$voice")
                    .header("xi-api-key", key)
                    .header("Accept", "audio/mpeg")
                    .post(body)
                    .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "ElevenLabs HTTP ${response.code}")
                    if (response.code == 401 || response.code == 403) _status.value = "Pro voice key was refused; using phone voice"
                    return@use null
                }
                val dir = File(context.cacheDir, "yaws_dub").apply { mkdirs() }
                File(dir, "line_$index.mp3").also { file -> file.outputStream().use { response.body.byteStream().copyTo(it) } }
            }
        }.getOrNull()
    }

    // endregion

    // region playback sync

    private suspend fun currentPositionOnMain(): Long = withContext(Dispatchers.Main) { EnhancedPlayerManager.getInstance().getPlayer()?.currentPosition ?: 0L }

    private suspend fun playbackLoop(usePro: Boolean) {
        var next = 0
        var lastPosition = -1L
        var wasPlaying = false
        while (scope.isActive && _active.value) {
            val player = EnhancedPlayerManager.getInstance().getPlayer()
            if (player == null) {
                delay(500)
                continue
            }
            // A new video ends this session; the viewer picks the language again for it.
            val mediaId = player.currentMediaItem?.mediaId
            if (sessionVideo != null && mediaId != null && mediaId != sessionVideo) {
                val lang = _language.value
                appContext?.let { start(it, lang) }
                return
            }
            val position = player.currentPosition
            val playing = player.isPlaying
            if (!playing) {
                if (wasPlaying) {
                    tts?.stop()
                    mediaPlayer?.pause()
                }
                wasPlaying = false
                delay(250)
                continue
            }
            wasPlaying = true
            if (lastPosition >= 0 && abs(position - lastPosition) > 2_500) {
                // Seeked: drop what was queued and pick up from the new position.
                tts?.stop()
                releaseMediaPlayer()
                next = cues.indexOfFirst { it.endMs > position }.let { if (it < 0) cues.size else it }
            }
            lastPosition = position
            while (next < cues.size && cues[next].startMs <= position + 150) {
                val cue = cues[next]
                if (cue.endMs >= position - 600) speakLine(next, position, usePro)
                next++
            }
            delay(TICK_MS)
        }
    }

    private fun speakLine(
        index: Int,
        position: Long,
        usePro: Boolean,
    ) {
        val text = textFor(index)
        if (text.isBlank()) return
        val cue = cues[index]
        val nextStart = cues.getOrNull(index + 1)?.startMs ?: (cue.endMs + 1_500)
        val windowMs = (maxOf(cue.endMs, nextStart) - position).coerceAtLeast(800L)

        if (usePro) {
            val file = proAudio[index]
            if (file != null && file.exists()) {
                playProFile(file)
                return
            }
        }
        val engine = tts ?: return
        val neededRate = text.length / (windowMs / 1000f) / CHARS_PER_SECOND
        engine.setSpeechRate(neededRate.coerceIn(0.9f, 1.9f))
        val mode = if (speakingCount > 1) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        if (mode == TextToSpeech.QUEUE_FLUSH) speakingCount = 0
        speakingCount++
        engine.speak(text, mode, Bundle(), "yaws_line_$index")
    }

    private fun playProFile(file: File) {
        releaseMediaPlayer()
        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                speakingCount = 0
                restoreVolume(immediate = false)
            }
            mp.prepare()
            speakingCount = 1
            duck()
            mp.start()
            mediaPlayer = mp
        }.onFailure {
            mp.release()
            Log.w(TAG, "pro line playback failed", it)
        }
    }

    private fun releaseMediaPlayer() {
        mediaPlayer?.let { runCatching { it.stop() } }
        mediaPlayer?.release()
        mediaPlayer = null
    }

    private fun duck() {
        restoreJob?.cancel()
        EnhancedPlayerManager.getInstance().getPlayer()?.volume = originalVolume * DUCKED_VOLUME
    }

    private fun lineFinished() {
        speakingCount = (speakingCount - 1).coerceAtLeast(0)
        if (speakingCount == 0) restoreVolume(immediate = false)
    }

    private fun restoreVolume(immediate: Boolean) {
        restoreJob?.cancel()
        if (immediate) {
            EnhancedPlayerManager.getInstance().getPlayer()?.volume = originalVolume
            return
        }
        // A short pause between two lines should not pump the music up and down.
        restoreJob =
            scope.launch {
                delay(450)
                if (speakingCount == 0) EnhancedPlayerManager.getInstance().getPlayer()?.volume = originalVolume
            }
    }

    // endregion
}

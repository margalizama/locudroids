package com.locudroids.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import com.locudroids.app.ai.ShowCue
import com.locudroids.app.data.DjSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Un aviso corto para leer en voz alta: una notificación, un reporte de tráfico, un comentario sobre la canción de otra app. */
class Flash(
    val cue: ShowCue,
    /** false = solo voz local (el texto no sale del teléfono). */
    val useGemini: Boolean,
    val label: String,
    /** Se revisa justo antes de hablar: si ya no aplica (cambió la canción), se descarta. */
    val stillValid: () -> Boolean = { true },
)

/**
 * Lee avisos de uno en uno. Mientras habla pide el "foco de audio" para que lo que suene (esta app, Spotify, YouTube...)
 * baje el volumen, y lo suelta al terminar.
 */
class FlashSpeaker(
    context: Context,
    scope: CoroutineScope,
    private val director: VoiceDirector,
    private val settings: () -> DjSettings,
) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val pcm = PcmPlayer()
    private val queue = Channel<Flash>(capacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch {
            for (flash in queue) {
                try {
                    speak(flash)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Aviso fallido (${flash.label}): ${e.message}")
                } finally {
                    DjBus.setFlashing(false)
                }
            }
        }
    }

    fun enqueue(flash: Flash) {
        queue.trySend(flash)
    }

    private suspend fun speak(flash: Flash) {
        val base = settings()
        val s = if (flash.useGemini) base else base.copy(geminiApiKey = "")
        val clip = director.makeClip(flash.cue, s)
        if (clip.pcm == null) {
            DjBus.setVoiceInfo("Aviso omitido (${flash.label}): ${clip.note ?: "sin voz disponible"}")
            return
        }
        // Si los locutores del programa están hablando, se espera su turno.
        var waited = 0L
        while (DjBus.speaking.value && waited < MAX_WAIT_MS) {
            delay(300)
            waited += 300
        }
        if (!flash.stillValid()) return

        DjBus.setFlashing(true)
        // Sin foco de audio (hay una llamada, por ejemplo) no se habla.
        val request = requestFocus() ?: return
        try {
            delay(FOCUS_SETTLE_MS)
            DjBus.setOnAir(flash.cue.lines.firstOrNull()?.who)
            DjBus.setLine(flash.cue.lines.joinToString("\n") { "${it.who}: ${it.text}" })
            DjBus.setVoiceInfo("${flash.label} · " + if (clip.source == VoiceSource.GEMINI) "Voz: Gemini" else "Voz: local")
            director.play(clip)
            delay(FOCUS_SETTLE_MS)
        } finally {
            DjBus.setOnAir(null)
            audio.abandonAudioFocusRequest(request)
            DjBus.setFlashing(false)
        }
    }

    private fun requestFocus(): AudioFocusRequest? {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        return if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) request else null
    }

    private companion object {
        const val TAG = "FlashSpeaker"
        const val MAX_WAIT_MS = 20_000L
        const val FOCUS_SETTLE_MS = 250L
    }
}

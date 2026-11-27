package com.locudroids.app.player

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import com.locudroids.app.ai.CuePlanner
import com.locudroids.app.ai.ShowWriter
import com.locudroids.app.ai.Slot
import com.locudroids.app.ai.SongInfo
import com.locudroids.app.ai.TrackPlan
import com.locudroids.app.data.DjSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Los locutores comentan lo que suena en OTROS reproductores (Spotify, YouTube Music...).
 * Android no deja tomar el audio de otra app, pero sí leer qué canción suena (la sesión de medios) con el permiso de notificaciones.
 * Cuando cambia la canción se pide un comentario a Gemini y se dice encima, bajando el volumen de esa app.
 */
class ExternalDj(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: () -> DjSettings,
    private val speaker: FlashSpeaker,
) {
    private val writer = ShowWriter()
    private val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val component = ComponentName(context, NotificationReaderService::class.java)

    private class Attached(val controller: MediaController, val callback: MediaController.Callback)

    private val attached = HashMap<MediaSession.Token, Attached>()
    private var registered = false
    private var pending: Job? = null

    private var songs = 0
    private var lastKey: String? = null
    private var lastStart = 0L
    private var lastSpoke: String? = null

    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { list -> sync(list.orEmpty()) }

    /** Se llama al abrir la app, al conectar el servicio de notificaciones y cada vez que cambian los ajustes. */
    fun refresh() {
        val s = settings()
        val want = s.extEnabled && s.extApps.isNotEmpty()
        try {
            if (want) {
                if (!registered) {
                    manager.addOnActiveSessionsChangedListener(listener, component)
                    registered = true
                }
                sync(manager.getActiveSessions(component))
            } else if (registered) {
                manager.removeOnActiveSessionsChangedListener(listener)
                registered = false
                detachAll()
            }
        } catch (e: SecurityException) {
            // Falta el permiso de notificaciones: no hay nada que hacer hasta que lo den.
            registered = false
            detachAll()
        }
    }

    private fun sync(list: List<MediaController>) {
        val s = settings()
        val wanted = list.filter { it.packageName in s.extApps && it.packageName != context.packageName }
        val tokens = wanted.map { it.sessionToken }.toSet()
        attached.keys.filter { it !in tokens }.forEach { detach(it) }
        for (c in wanted) {
            val token = c.sessionToken
            if (token in attached) continue
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = schedule(c)
                override fun onPlaybackStateChanged(state: PlaybackState?) = schedule(c)
            }
            c.registerCallback(cb)
            attached[token] = Attached(c, cb)
            // Lo que ya suena al conectar no se anuncia: solo las canciones que vengan después.
            keyOf(c)?.let { lastKey = it }
        }
    }

    private fun detach(token: MediaSession.Token) {
        attached.remove(token)?.let { runCatching { it.controller.unregisterCallback(it.callback) } }
    }

    private fun detachAll() {
        attached.keys.toList().forEach { detach(it) }
        pending?.cancel()
    }

    private fun schedule(c: MediaController) {
        pending?.cancel()
        // Pequeña espera: al cambiar de canción el título y el estado llegan en momentos distintos.
        pending = scope.launch {
            delay(SETTLE_MS)
            evaluate(c)
        }
    }

    private fun keyOf(c: MediaController): String? {
        val md = c.metadata ?: return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        if (title.isBlank()) return null
        return "${c.packageName}|$title|${artistOf(md).orEmpty()}"
    }

    private fun artistOf(md: MediaMetadata): String? =
        (md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun evaluate(c: MediaController) {
        val s = settings()
        if (!s.extEnabled || !s.djEnabled) return
        val md = c.metadata ?: return
        if (c.playbackState?.state != PlaybackState.STATE_PLAYING) return
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = artistOf(md)
        if (title.isBlank() || isAd(title, artist)) return
        val key = keyOf(c) ?: return
        if (key == lastKey) return
        lastKey = key
        lastStart = System.currentTimeMillis()
        songs++

        val duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 }
        val plan = CuePlanner.plan(RideState.levelFor(s), songs, duration, prevHadOutro = false)
        if (Slot.INTRO !in plan.slots) return

        val album = md.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotEmpty() }
        val song = SongInfo(title, artist, album)
        val first = songs == 1
        val myKey = key
        scope.launch {
            try {
                val only = TrackPlan(setOf(Slot.INTRO), introIsTag = false)
                val ctx = writer.context(song, null, only, s, first, lastSpoke)
                val show = writer.write(ctx, s)
                val cue = show.cues.firstOrNull { it.slot == Slot.INTRO } ?: return@launch
                lastSpoke = cue.lines.lastOrNull()?.who
                speaker.enqueue(
                    Flash(
                        cue = cue,
                        useGemini = true,
                        label = "Comentario en ${c.packageName.substringAfterLast('.')}",
                        stillValid = {
                            lastKey == myKey &&
                                System.currentTimeMillis() - lastStart < MAX_LATE_MS &&
                                c.playbackState?.state == PlaybackState.STATE_PLAYING
                        },
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo comentar la canción: ${e.message}")
            }
        }
    }

    /** Spotify y otras apps ponen anuncios como si fueran una canción; no se comentan. */
    private fun isAd(title: String, artist: String?): Boolean {
        val t = title.lowercase()
        val a = artist?.lowercase().orEmpty()
        return t in AD_TITLES || a in AD_TITLES || (a == "spotify" && t.startsWith("spotify"))
    }

    private companion object {
        const val TAG = "ExternalDj"
        const val SETTLE_MS = 1_500L
        const val MAX_LATE_MS = 45_000L
        val AD_TITLES = setOf("advertisement", "publicidad", "anuncio", "spotify", "ad")
    }
}

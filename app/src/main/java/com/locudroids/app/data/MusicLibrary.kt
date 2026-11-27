package com.locudroids.app.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Song(
    val id: Long,
    val title: String,
    val artist: String?,
    val album: String?,
    val year: Int?,
    val durationMs: Long,
    /** Ruta completa del archivo. */
    val path: String,
    /** Carpeta que contiene al archivo. */
    val folder: String,
    /** Dirección para reproducir si la canción está en un servidor de red (http, https o ftp); null si es del teléfono. */
    val remote: String? = null,
) {
    val isRemote: Boolean get() = remote != null

    val uri: Uri get() = remote?.let { Uri.parse(it) } ?: MusicLibrary.uriFor(id)

    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setRecordingYear(year)
                .setExtras(Bundle().apply {
                    putLong(MusicLibrary.EXTRA_DURATION, durationMs)
                    putString(MusicLibrary.EXTRA_PATH, path)
                })
                .build()
        )
        .build()
}

/** Escanea los MP3 del teléfono usando MediaStore. */
object MusicLibrary {

    /** Clave en los extras del MediaItem con la duración de la canción (ms). */
    const val EXTRA_DURATION = "durationMs"

    /** Clave en los extras del MediaItem con la ruta del archivo (identifica la canción en listas y estadísticas). */
    const val EXTRA_PATH = "path"

    private val collection: Uri
        get() = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

    fun uriFor(id: Long): Uri = ContentUris.withAppendedId(collection, id)

    @Suppress("DEPRECATION")
    suspend fun scan(context: Context): List<Song> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND " +
            "${MediaStore.Audio.Media.MIME_TYPE} = ? AND " +
            "${MediaStore.Audio.Media.DURATION} >= 30000"
        val args = arrayOf("audio/mpeg")
        val order = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        val songs = mutableListOf<Song>()
        context.contentResolver.query(collection, projection, selection, args, order)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val yearCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
            val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            while (c.moveToNext()) {
                val path = c.getString(dataCol).orEmpty()
                songs += Song(
                    id = c.getLong(idCol),
                    title = c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Sin título",
                    artist = c.getString(artistCol).cleanTag(),
                    album = c.getString(albumCol).cleanTag(),
                    year = c.getInt(yearCol).takeIf { it in 1900..2100 },
                    durationMs = c.getLong(durCol),
                    path = path,
                    folder = path.substringBeforeLast('/', ""),
                )
            }
        }
        songs
    }

    /** MediaStore usa "<unknown>" cuando no hay etiqueta. */
    private fun String?.cleanTag(): String? =
        this?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }
}

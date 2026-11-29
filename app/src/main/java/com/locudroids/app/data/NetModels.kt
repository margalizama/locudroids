package com.locudroids.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID

/** Tipos de servidor de música en red. */
enum class NetType(val label: String, val hint: String) {
    WEBDAV(
        "WebDAV",
        "Dirección completa, por ejemplo http://100.64.0.5:8080/musica. Sirve Nextcloud, Synology, rclone serve webdav...",
    ),
    HTTP(
        "HTTP (lista de archivos)",
        "Una carpeta web con lista de archivos (nginx autoindex, python -m http.server...). Ej.: http://100.64.0.5:8000/",
    ),
    FTP(
        "FTP",
        "Ej.: ftp://100.64.0.5:21/Musica (el puerto y la carpeta son opcionales).",
    ),
}

/** Un servidor de música. [address] es la URL (WebDAV / HTTP) o ftp://servidor[:puerto]/carpeta. */
data class NetSource(
    val id: String,
    val type: NetType,
    val name: String,
    val address: String,
    val user: String = "",
    val password: String = "",
) {
    companion object {
        fun newId(): String = UUID.randomUUID().toString().take(8)
    }
}

/** Servidores guardados en el teléfono (con sus contraseñas, en el almacenamiento privado de la app). */
class NetSourceRepository(private val file: File, private val io: CoroutineScope? = null) {

    private val _sources = MutableStateFlow(load())
    val sources: StateFlow<List<NetSource>> = _sources.asStateFlow()

    fun get(id: String): NetSource? = _sources.value.firstOrNull { it.id == id }

    fun upsert(source: NetSource) = change { all ->
        if (all.any { it.id == source.id }) all.map { if (it.id == source.id) source else it } else all + source
    }

    fun remove(id: String) = change { all -> all.filterNot { it.id == id } }

    private fun change(transform: (List<NetSource>) -> List<NetSource>) {
        _sources.update(transform)
        val snapshot = _sources.value
        if (io != null) io.launch { persist(snapshot) } else persist(snapshot)
    }

    private fun persist(list: List<NetSource>) {
        synchronized(this) { file.writeAtomic(toJson(list).toString()) }
    }

    private fun load(): List<NetSource> {
        val arr = file.readJson()?.optJSONArray("sources") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { return@mapNotNull null }
            val type = NetType.entries.firstOrNull { it.name == o.optString("type") } ?: return@mapNotNull null
            NetSource(id, type, o.optString("name", "Servidor"), o.optString("address"), o.optString("user"), o.optString("password"))
        }
    }

    companion object {
        fun toJson(list: List<NetSource>): JSONObject = JSONObject().put(
            "sources",
            JSONArray().also { arr ->
                list.forEach {
                    arr.put(
                        JSONObject().put("id", it.id).put("type", it.type.name).put("name", it.name)
                            .put("address", it.address).put("user", it.user).put("password", it.password)
                    )
                }
            },
        )
    }
}

/** El índice de canciones encontradas en cada servidor: se guarda para verlas sin conexión (reproducirlas sí necesita red). */
class NetLibrary(private val file: File, private val io: CoroutineScope? = null) {

    private var bySource: Map<String, List<Song>> = load()
    private val _songs = MutableStateFlow(bySource.values.flatten())

    /** Todas las canciones de todos los servidores. */
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    fun allNow(): List<Song> = _songs.value

    fun replace(sourceId: String, list: List<Song>) = change { it + (sourceId to list) }

    fun remove(sourceId: String) = change { it - sourceId }

    private fun change(transform: (Map<String, List<Song>>) -> Map<String, List<Song>>) {
        val snapshot = synchronized(this) {
            bySource = transform(bySource)
            _songs.value = bySource.values.flatten()
            bySource
        }
        if (io != null) io.launch { persist(snapshot) } else persist(snapshot)
    }

    private fun persist(map: Map<String, List<Song>>) {
        synchronized(this) { file.writeAtomic(toJson(map).toString()) }
    }

    private fun load(): Map<String, List<Song>> {
        val arr = file.readJson()?.optJSONArray("songs") ?: return emptyMap()
        val out = LinkedHashMap<String, MutableList<Song>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = o.optString("s")
            val path = o.optString("p")
            val url = o.optString("u")
            if (sid.isBlank() || path.isBlank() || url.isBlank()) continue
            val artist = if (o.isNull("a")) null else o.optString("a").ifBlank { null }
            out.getOrPut(sid) { mutableListOf() } += NetNames.song(path, o.optString("t", "Sin título"), artist, url)
        }
        return out
    }

    companion object {
        fun toJson(map: Map<String, List<Song>>): JSONObject = JSONObject().put(
            "songs",
            JSONArray().also { arr ->
                for ((sid, list) in map) for (s in list) {
                    arr.put(
                        JSONObject().put("s", sid).put("p", s.path).put("t", s.title)
                            .put("a", s.artist ?: JSONObject.NULL).put("u", s.remote)
                    )
                }
            },
        )
    }
}

/** Usuario y contraseña de cada servidor, para añadirlos al abrir una canción (por servidor y puerto). */
object NetAuth {
    private val HOST = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://(?:[^@/]*@)?(\\[[^]]+]|[^/:?#]+)(?::(\\d+))?")

    @Volatile
    private var creds: Map<String, Pair<String, String>> = emptyMap()

    /** "servidor:puerto" de una dirección (con el puerto por defecto del protocolo), o null si no se entiende. */
    fun keyOf(url: String): String? {
        val m = HOST.find(url.trim()) ?: return null
        val scheme = m.groupValues[1].lowercase()
        val host = m.groupValues[2].lowercase()
        val port = m.groupValues[3].toIntOrNull() ?: when (scheme) {
            "https" -> 443
            "ftp" -> 21
            else -> 80
        }
        return "$host:$port"
    }

    fun update(sources: List<NetSource>) {
        creds = sources.mapNotNull { s -> keyOf(s.address)?.let { it to (s.user to s.password) } }.toMap()
    }

    fun credentials(url: String): Pair<String, String>? = keyOf(url)?.let { creds[it] }

    /** Cabecera "Authorization: Basic ..." para ese servidor, o null si no tiene usuario. */
    fun basicHeader(url: String): String? {
        val (user, pass) = credentials(url) ?: return null
        if (user.isBlank()) return null
        return basicHeaderFor(user, pass)
    }

    fun basicHeaderFor(user: String, password: String): String =
        "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))
}

/** Nombres, identificadores y direcciones de las canciones de red. */
object NetNames {
    val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")

    private val TRACK_NUMBER = Regex("^\\s*\\d{1,3}\\s*[-._)]\\s*|^\\s*\\d{2,3}\\s+")

    fun isAudio(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in AUDIO_EXT

    /** Identificador numérico estable (negativo, para no chocar con los de MediaStore) a partir de la ruta. */
    fun idFor(path: String): Long {
        var h = -3750763034362895579L
        for (b in path.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xff)
            h *= 1099511628211L
        }
        return -((h ushr 2) + 1)
    }

    /** "03 - Artista - Título.mp3" → (Artista, Título). Sin " - " no se adivina el artista. */
    fun titleParts(fileName: String): Pair<String?, String> {
        var base = fileName.substringBeforeLast('.', fileName).replace('_', ' ').trim()
        base = TRACK_NUMBER.replaceFirst(base, "").trim()
        val parts = base.split(" - ")
        return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            parts[0].trim() to parts[1].trim()
        } else {
            null to base.ifBlank { fileName }
        }
    }

    /** [path] es la ruta propia de la app ("net://servidor/carpeta/archivo.mp3"); [remote] la dirección real para reproducir. */
    fun song(path: String, title: String, artist: String?, remote: String): Song = Song(
        id = idFor(path),
        title = title,
        artist = artist,
        album = null,
        year = null,
        durationMs = 0L,
        path = path,
        folder = path.substringBeforeLast('/', ""),
        remote = remote,
    )

    fun encodeSegment(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Ruta con cada tramo codificado para una URL: "/Mi música/a b.mp3" → "/Mi%20m%C3%BAsica/a%20b.mp3". */
    fun encodePath(path: String): String = path.split('/').joinToString("/") { if (it.isEmpty()) it else encodeSegment(it) }
}

/** Dirección FTP separada en partes. */
data class FtpAddress(val host: String, val port: Int, val path: String) {
    fun url(path: String): String = "ftp://$host:$port" + NetNames.encodePath(path)

    companion object {
        /** Acepta "ftp://host:2121/Musica", "host/Musica" o solo "host". Null si no hay servidor. */
        fun parse(address: String): FtpAddress? {
            var rest = address.trim().removePrefix("ftp://").removePrefix("FTP://")
            if (rest.isBlank()) return null
            if (rest.contains('@')) rest = rest.substringAfter('@')
            val hostPort = rest.substringBefore('/')
            val path = "/" + rest.substringAfter('/', "").trim('/')
            val host = hostPort.substringBefore(':').trim()
            if (host.isEmpty()) return null
            val port = hostPort.substringAfter(':', "").toIntOrNull() ?: 21
            return FtpAddress(host, port, if (path == "/") "/" else path)
        }
    }
}

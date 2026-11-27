package com.locudroids.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Un archivo o carpeta encontrado al listar un servidor. [url] ya viene codificada. */
data class NetEntry(val url: String, val isDir: Boolean)

object WebDavParser {
    /** Lee la respuesta (207 Multi-Status) de un PROPFIND. Se omite la propia carpeta consultada. */
    fun parse(xml: String, requestUrl: String): List<NetEntry> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = try {
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            return emptyList()
        }
        val responses = doc.getElementsByTagNameNS("*", "response")
        val self = normalize(requestUrl)
        val out = ArrayList<NetEntry>()
        for (i in 0 until responses.length) {
            val node = responses.item(i) as? org.w3c.dom.Element ?: continue
            val href = node.getElementsByTagNameNS("*", "href").item(0)?.textContent?.trim().orEmpty()
            if (href.isEmpty()) continue
            val isDir = node.getElementsByTagNameNS("*", "collection").length > 0
            val url = absolute(requestUrl, href)
            if (normalize(url) == self) continue
            out += NetEntry(url, isDir)
        }
        return out
    }

    private fun normalize(url: String): String = url.trimEnd('/')

    /** Une el href (ruta o URL completa) con el servidor de la consulta. */
    fun absolute(requestUrl: String, href: String): String {
        if (href.startsWith("http://") || href.startsWith("https://")) return href
        val origin = Regex("^[a-zA-Z]+://[^/]+").find(requestUrl)?.value ?: return href
        if (href.startsWith("/")) return origin + href
        val base = if (requestUrl.endsWith("/")) requestUrl else requestUrl.substringBeforeLast('/') + "/"
        return base + href
    }
}

object HtmlIndexParser {
    private val LINK = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    /** Enlaces de una lista de archivos web que quedan dentro de [pageUrl] (sin subir de carpeta ni salir del servidor). */
    fun parse(html: String, pageUrl: String): List<NetEntry> {
        val dir = if (pageUrl.endsWith("/")) pageUrl else "$pageUrl/"
        val out = LinkedHashMap<String, NetEntry>()
        for (m in LINK.findAll(html)) {
            val href = m.groupValues[1].trim().replace(" ", "%20").removePrefix("./")
            if (href.isEmpty() || href.startsWith("../") || href.contains("/../") || href.startsWith("#") || href.startsWith("?") || href.contains('?') ||
                href.startsWith("mailto:") || href.startsWith("javascript:")
            ) continue
            val url = WebDavParser.absolute(dir, href)
            if (!url.startsWith(dir) || url == dir) continue
            out.putIfAbsent(url, NetEntry(url, url.endsWith("/")))
        }
        return out.values.toList()
    }
}

/** Recorre un servidor y devuelve sus canciones. Bloqueante: llamar desde Dispatchers.IO. */
class NetScanner(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    /** [alive] devuelve false para cancelar; [onFound] recibe cuántas canciones van. */
    fun scan(source: NetSource, alive: () -> Boolean = { true }, onFound: (Int) -> Unit = {}): List<Song> = when (source.type) {
        NetType.WEBDAV -> scanWeb(source, alive, onFound, dav = true)
        NetType.HTTP -> scanWeb(source, alive, onFound, dav = false)
        NetType.FTP -> scanFtp(source, alive, onFound)
    }

    // ---------------------------------------------------------------- WebDAV y HTTP

    private fun scanWeb(source: NetSource, alive: () -> Boolean, onFound: (Int) -> Unit, dav: Boolean): List<Song> {
        val root = source.address.trim().replace(" ", "%20").let { if (it.endsWith("/")) it else "$it/" }
        val basePath = decodedPath(root) ?: throw IOException("La dirección no es válida: ${source.address}")
        val songs = ArrayList<Song>()
        val seenDirs = HashSet<String>()
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(root to 0)
        seenDirs += root.trimEnd('/')
        var folders = 0
        while (queue.isNotEmpty() && alive() && songs.size < MAX_SONGS && folders < MAX_FOLDERS) {
            val (dir, depth) = queue.removeFirst()
            folders++
            val entries = try {
                if (dav) propfind(dir, source) else listing(dir, source)
            } catch (e: IOException) {
                if (dir == root) throw e else continue // una subcarpeta con error no cancela todo
            }
            for (e in entries) {
                val decoded = decodedPath(e.url) ?: continue
                if (e.isDir) {
                    if (depth < MAX_DEPTH && seenDirs.add(e.url.trimEnd('/'))) queue.add(e.url.let { if (it.endsWith("/")) it else "$it/" } to depth + 1)
                } else {
                    val name = decoded.substringAfterLast('/')
                    if (!NetNames.isAudio(name)) continue
                    val rel = decoded.removePrefix(basePath).trim('/')
                    val path = "net://${source.id}/$rel"
                    val (artist, title) = NetNames.titleParts(name)
                    songs += NetNames.song(path, title, artist, e.url)
                    if (songs.size % 25 == 0) onFound(songs.size)
                }
            }
        }
        onFound(songs.size)
        return songs.distinctBy { it.path }.sortedBy { it.path.lowercase() }
    }

    private fun decodedPath(url: String): String? = try {
        URI(url.replace(" ", "%20")).path
    } catch (e: Exception) {
        null
    }

    private fun propfind(dir: String, source: NetSource): List<NetEntry> {
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = Request.Builder().url(dir).method("PROPFIND", body).header("Depth", "1").auth(source).build()
        return WebDavParser.parse(execute(request), dir)
    }

    private fun listing(dir: String, source: NetSource): List<NetEntry> {
        val request = Request.Builder().url(dir).get().auth(source).build()
        return HtmlIndexParser.parse(execute(request), dir)
    }

    private fun Request.Builder.auth(source: NetSource): Request.Builder {
        if (source.user.isBlank()) return this
        return header("Authorization", NetAuth.basicHeaderFor(source.user, source.password))
    }

    private fun execute(request: Request): String {
        client.newCall(request).execute().use { r ->
            when {
                r.code == 401 || r.code == 403 -> throw IOException("HTTP ${r.code}: usuario o contraseña incorrectos")
                r.code == 404 -> throw IOException("HTTP 404: no existe esa dirección")
                r.code != 207 && !r.isSuccessful -> throw IOException("HTTP ${r.code}")
            }
            return r.body?.string().orEmpty()
        }
    }

    // ---------------------------------------------------------------- FTP

    private fun scanFtp(source: NetSource, alive: () -> Boolean, onFound: (Int) -> Unit): List<Song> {
        val addr = FtpAddress.parse(source.address) ?: throw IOException("La dirección FTP no es válida: ${source.address}")
        val ftp = FTPClient()
        val songs = ArrayList<Song>()
        try {
            ftp.connectTimeout = 10_000
            ftp.defaultTimeout = 30_000
            ftp.controlEncoding = "UTF-8"
            ftp.connect(addr.host, addr.port)
            val user = source.user.ifBlank { "anonymous" }
            val pass = if (source.user.isBlank()) "locudroids@" else source.password
            if (!ftp.login(user, pass)) throw IOException("FTP: usuario o contraseña incorrectos")
            ftp.enterLocalPassiveMode()
            ftp.setFileType(FTP.BINARY_FILE_TYPE)

            var folders = 0
            fun walk(path: String, depth: Int) {
                if (!alive() || songs.size >= MAX_SONGS || folders >= MAX_FOLDERS) return
                folders++
                val items = try {
                    ftp.listFiles(path)
                } catch (e: IOException) {
                    if (path == addr.path) throw e else return
                }
                for (f in items.orEmpty()) {
                    val name = f.name ?: continue
                    if (name == "." || name == "..") continue
                    val full = path.trimEnd('/') + "/" + name
                    when {
                        f.isDirectory -> if (depth < MAX_DEPTH) walk(full, depth + 1)
                        f.isFile && NetNames.isAudio(name) -> {
                            val rel = full.removePrefix(addr.path).trim('/')
                            val (artist, title) = NetNames.titleParts(name)
                            songs += NetNames.song("net://${source.id}/$rel", title, artist, addr.url(full))
                            if (songs.size % 25 == 0) onFound(songs.size)
                        }
                    }
                }
            }
            walk(addr.path, 0)
            onFound(songs.size)
        } finally {
            try {
                if (ftp.isConnected) ftp.disconnect()
            } catch (_: IOException) {
            }
        }
        return songs.sortedBy { it.path.lowercase() }
    }

    private companion object {
        const val MAX_SONGS = 10_000
        const val MAX_FOLDERS = 2_000
        const val MAX_DEPTH = 8
        const val PROPFIND_BODY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>"
    }
}

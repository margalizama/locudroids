package com.locudroids.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import com.locudroids.app.data.NetAuth
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.time.Duration

/**
 * Cómo se abren las canciones: las del teléfono como siempre, las de servidores web con su usuario y contraseña
 * (si el servidor los tiene guardados), y las de FTP con el lector de abajo.
 */
@UnstableApi
object NetDataSources {
    fun factory(context: Context): DataSource.Factory {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        val standard = DefaultDataSource.Factory(context.applicationContext, http)
        val routing = DataSource.Factory { RoutingDataSource(standard.createDataSource(), FtpDataSource()) }
        return ResolvingDataSource.Factory(routing) { spec ->
            val scheme = spec.uri.scheme?.lowercase()
            val header = if (scheme == "http" || scheme == "https") NetAuth.basicHeader(spec.uri.toString()) else null
            if (header != null) spec.withAdditionalHeaders(mapOf("Authorization" to header)) else spec
        }
    }
}

/** Reparte cada apertura: ftp:// va al lector de FTP, todo lo demás al lector normal. */
@UnstableApi
private class RoutingDataSource(
    private val standard: DataSource,
    private val ftp: DataSource,
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        standard.addTransferListener(transferListener)
        ftp.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val chosen = if (dataSpec.uri.scheme.equals("ftp", ignoreCase = true)) ftp else standard
        active = chosen
        return chosen.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }
}

/**
 * Lee un archivo de un servidor FTP. Cada apertura usa una conexión nueva (modo pasivo), y para saltar a otro punto
 * de la canción abre otra empezando donde se pide.
 */
@UnstableApi
class FtpDataSource : BaseDataSource(/* isNetwork = */ true) {
    private var client: FTPClient? = null
    private var stream: InputStream? = null
    private var currentUri: Uri? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var transferring = false

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)
        val host = dataSpec.uri.host ?: throw IOException("Dirección FTP sin servidor")
        val port = if (dataSpec.uri.port == -1) 21 else dataSpec.uri.port
        val path = dataSpec.uri.path ?: "/"
        val creds = NetAuth.credentials(dataSpec.uri.toString())
        val user = creds?.first?.takeIf { it.isNotBlank() } ?: "anonymous"
        val pass = if (creds?.first.isNullOrBlank()) "locudroids@" else creds!!.second

        val c = FTPClient()
        client = c
        try {
            c.connectTimeout = 15_000
            c.defaultTimeout = 30_000
            c.controlEncoding = "UTF-8"
            c.connect(host, port)
            if (!c.login(user, pass)) throw IOException("FTP: usuario o contraseña incorrectos")
            c.enterLocalPassiveMode()
            c.setFileType(FTP.BINARY_FILE_TYPE)
            c.setDataTimeout(Duration.ofSeconds(30))
            val size = c.getSize(path)?.trim()?.toLongOrNull()
            if (dataSpec.position > 0) c.restartOffset = dataSpec.position
            val s = c.retrieveFileStream(path) ?: throw IOException("FTP: no se pudo abrir el archivo (${c.replyString?.trim()})")
            stream = s
            remaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                size != null -> (size - dataSpec.position).coerceAtLeast(0L)
                else -> C.LENGTH_UNSET.toLong()
            }
        } catch (e: IOException) {
            close()
            throw e
        }
        transferring = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val unknown = remaining == C.LENGTH_UNSET.toLong()
        val toRead = if (unknown) length else minOf(remaining, length.toLong()).toInt()
        val n = stream?.read(buffer, offset, toRead) ?: return C.RESULT_END_OF_INPUT
        if (n == -1) {
            if (!unknown) throw EOFException()
            return C.RESULT_END_OF_INPUT
        }
        if (!unknown) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        try {
            stream?.close()
        } catch (_: IOException) {
        }
        try {
            if (client?.isConnected == true) client?.disconnect()
        } catch (_: IOException) {
        }
        stream = null
        client = null
        currentUri = null
        if (transferring) {
            transferring = false
            transferEnded()
        }
    }
}

package com.locudroids.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NetTest {
    private val davXml = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns">
 <d:response><d:href>/remote.php/dav/files/ana/Musica/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/ana/Musica/Rock%20Cl%C3%A1sico/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/ana/Musica/01%20-%20Soda%20Stereo%20-%20Persiana%20Americana.mp3</d:href>
  <d:propstat><d:prop><d:resourcetype/></d:prop></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/ana/Musica/notas.txt</d:href>
  <d:propstat><d:prop><d:resourcetype/></d:prop></d:propstat></d:response>
</d:multistatus>"""

    @Test
    fun davParsesFilesAndFoldersWithoutSelf() {
        val list = WebDavParser.parse(davXml, "http://100.64.0.5:8080/remote.php/dav/files/ana/Musica/")
        assertEquals(3, list.size)
        assertTrue(list[0].isDir)
        assertEquals("http://100.64.0.5:8080/remote.php/dav/files/ana/Musica/Rock%20Cl%C3%A1sico/", list[0].url)
        assertFalse(list[1].isDir)
        assertTrue(list[1].url.endsWith("Persiana%20Americana.mp3"))
    }

    @Test
    fun davBadXmlGivesEmpty() {
        assertTrue(WebDavParser.parse("<html>no</html", "http://x/").isEmpty())
    }

    @Test
    fun htmlIndexKeepsOnlyChildren() {
        val html = """<html><body>
            <a href="../">../</a>
            <a href="?C=N;O=D">Name</a>
            <a href="Rock/">Rock/</a>
            <a href="song one.mp3">song one.mp3</a>
            <a href="/otra/cosa.mp3">fuera</a>
            <a href="https://otro.com/x.mp3">externo</a>
            <a href="#top">top</a>
        </body></html>"""
        val list = HtmlIndexParser.parse(html, "http://100.64.0.5:8000/musica/")
        assertEquals(2, list.size)
        assertEquals("http://100.64.0.5:8000/musica/Rock/", list[0].url)
        assertTrue(list[0].isDir)
        assertEquals("http://100.64.0.5:8000/musica/song%20one.mp3", list[1].url)
    }

    @Test
    fun namesAndIds() {
        assertEquals("Soda Stereo" to "Persiana Americana", NetNames.titleParts("01 - Soda Stereo - Persiana Americana.mp3"))
        assertEquals(null to "Persiana Americana", NetNames.titleParts("03. Persiana_Americana.mp3"))
        assertEquals(null to "7 Rings", NetNames.titleParts("7 Rings.mp3"))
        assertTrue(NetNames.isAudio("a.FLAC"))
        assertFalse(NetNames.isAudio("a.txt"))
        val a = NetNames.idFor("net://x/a.mp3")
        assertTrue(a < 0)
        assertEquals(a, NetNames.idFor("net://x/a.mp3"))
        assertNotEquals(a, NetNames.idFor("net://x/b.mp3"))
        assertEquals("/Mi%20m%C3%BAsica/a%20b.mp3", NetNames.encodePath("/Mi música/a b.mp3"))
    }

    @Test
    fun ftpAddress() {
        assertEquals(FtpAddress("100.64.0.5", 2121, "/Musica/Rock"), FtpAddress.parse("ftp://100.64.0.5:2121/Musica/Rock/"))
        assertEquals(FtpAddress("srv", 21, "/"), FtpAddress.parse("srv"))
        assertEquals(FtpAddress("srv", 21, "/a"), FtpAddress.parse("ana:clave@srv/a"))
        assertNull(FtpAddress.parse("  "))
        assertEquals("ftp://srv:21/a%20b/c.mp3", FtpAddress("srv", 21, "/").url("/a b/c.mp3"))
    }

    @Test
    fun authByHostAndPort() {
        NetAuth.update(listOf(NetSource("1", NetType.WEBDAV, "x", "http://100.64.0.5:8080/musica", "ana", "clave")))
        assertEquals("100.64.0.5:8080", NetAuth.keyOf("http://100.64.0.5:8080/otra/ruta.mp3"))
        assertEquals("ana" to "clave", NetAuth.credentials("http://100.64.0.5:8080/otra/ruta.mp3"))
        assertNull(NetAuth.credentials("http://100.64.0.5:9090/x.mp3"))
        assertEquals("Basic YW5hOmNsYXZl", NetAuth.basicHeader("http://100.64.0.5:8080/x.mp3"))
        assertEquals("host:21", NetAuth.keyOf("ftp://HOST/x"))
        assertEquals("host:443", NetAuth.keyOf("https://host/x"))
    }

    @Test
    fun repositoriesPersist() {
        val dir = File.createTempFile("net", "").let { it.delete(); it.mkdirs(); it }
        val repo = NetSourceRepository(File(dir, "s.json"))
        val src = NetSource("a1", NetType.FTP, "Casa", "ftp://100.64.0.5/Musica", "u", "p")
        repo.upsert(src)
        assertEquals(listOf(src), NetSourceRepository(File(dir, "s.json")).sources.value)

        val lib = NetLibrary(File(dir, "i.json"))
        val song = NetNames.song("net://a1/Rock/a.mp3", "Título", "Artista", "ftp://100.64.0.5:21/Musica/Rock/a.mp3")
        lib.replace("a1", listOf(song))
        val again = NetLibrary(File(dir, "i.json")).allNow()
        assertEquals(1, again.size)
        assertEquals(song, again[0])
        assertTrue(again[0].isRemote)
        lib.remove("a1")
        assertTrue(NetLibrary(File(dir, "i.json")).allNow().isEmpty())
    }
}

package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.Batch
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.torrent.Torrents
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

class SitesTest {
    @Test
    fun knowsYouTubeLinks() {
        for (url in listOf(
            "https://www.youtube.com/watch?v=jNQXAC9IVRw", "https://youtu.be/jNQXAC9IVRw?si=x", "https://m.youtube.com/watch?app=desktop&v=jNQXAC9IVRw",
            "https://youtube.com/shorts/jNQXAC9IVRw", "https://music.youtube.com/watch?v=jNQXAC9IVRw",
            "https://www.youtube.com/playlist?list=PLabcdefghijk"
        )) assertTrue(url, YouTube.handles(url))
        for (url in listOf("https://www.youtube.com/", "https://www.youtube.com/feed/history", "https://notyoutube.com/watch?v=1", "https://a.example/?u=youtu.be/abcdef")) {
            assertFalse(url, YouTube.handles(url))
        }
    }

    @Test
    fun aVideoOpenedFromAMixIsStillOneVideo() {
        val plain = "https://www.youtube.com/watch?v=yr7JFNsz5dU"
        for (url in listOf(
            "https://m.youtube.com/watch?v=yr7JFNsz5dU&list=RDyr7JFNsz5dU&start_radio=1&pp=ygUHY2hvZ2FkYaAHAQ%3D%3D", "https://youtu.be/yr7JFNsz5dU?list=PL1&si=x",
            "https://youtube.com/shorts/yr7JFNsz5dU/", "https://www.youtube.com/watch?app=desktop&v=yr7JFNsz5dU", "https://www.youtube.com/live/yr7JFNsz5dU?feature=share"
        )) {
            assertEquals(plain, YouTube.videoLink(url))
            assertEquals("yr7JFNsz5dU", ServiceList.YouTube.streamLHFactory.fromUrl(YouTube.videoLink(url)).id)
        }
    }

    @Test
    fun knowsMegaLinks() {
        val key = "k5rWmLp3mxB0gsq07Ii67PLd9L0wq4KondFLDlfH3Uw"
        assertEquals(Mega.Link(false, "OFFRlbgR", key), Mega.parse("https://mega.nz/file/OFFRlbgR#$key"))
        assertEquals(Mega.Link(false, "OFFRlbgR", key), Mega.parse("https://mega.nz/#!OFFRlbgR!$key"))
        val short = key.take(22)
        assertEquals(Mega.Link(true, "OFFRlbgR", short), Mega.parse("https://mega.nz/folder/OFFRlbgR#$short"))
        assertEquals(Mega.Link(true, "OFFRlbgR", short, "abcdefgh"), Mega.parse("https://mega.nz/folder/OFFRlbgR#$short/file/abcdefgh"))
        assertNull(Mega.parse("https://mega.nz/file/OFFRlbgR"))
    }

    @Test
    fun decryptsMegaFilesFromAnyPosition() {
        val random = Random(4)
        val raw = random.nextBytes(32)
        val key = Mega.NodeKey(raw)
        val plain = random.nextBytes(5_000)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.aes, "AES"), IvParameterSpec(key.nonce + ByteArray(8)))
        val sent = cipher.doFinal(plain)
        val reader = FileKey(key.aes, key.nonce)
        for ((from, to) in listOf(0 to 5_000, 16 to 32, 17 to 18, 1_003 to 4_999, 4_096 to 5_000)) {
            val out = reader.decrypt(ByteBuffer.wrap(sent, from, to - from), from.toLong())
            assertArrayEquals(plain.copyOfRange(from, to), ByteArray(out.remaining()).also(out::get))
        }
    }

    @Test
    fun readsMegaFolders() {
        val random = Random(7)
        val share = random.nextBytes(16)
        fun wrap(key: ByteArray): String = Cipher.getInstance("AES/ECB/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(share, "AES"))
            Mega.encode(doFinal(key))
        }
        fun label(name: String, key: ByteArray): String = Cipher.getInstance("AES/CBC/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16)))
            val text = """MEGA{"n":"$name"}""".toByteArray()
            Mega.encode(doFinal(text.copyOf((text.size + 15) / 16 * 16)))
        }
        val file = random.nextBytes(32)
        val inner = random.nextBytes(16)
        val answer = """{"f":[
            {"h":"ROOTROOT","p":"xxxxxxxx","t":1,"a":"${label("Shared", share)}","k":"ROOTROOT:${wrap(share)}"},
            {"h":"INNERINN","p":"ROOTROOT","t":1,"a":"${label("Songs", inner)}","k":"ROOTROOT:${wrap(inner)}"},
            {"h":"FILEFILE","p":"INNERINN","t":0,"s":1234,"a":"${label("Tüne.mp3", Mega.NodeKey(file).aes)}","k":"other:AAAA/ROOTROOT:${wrap(file)}"}
        ]}"""
        val tree = Mega.readTree(Json.parseToJsonElement(answer) as JsonObject, share)
        assertEquals("ROOTROOT", tree.root)
        val node = tree.nodes.getValue("FILEFILE")
        assertEquals("Tüne.mp3", node.name)
        assertEquals(1234L, node.bytes)
        assertArrayEquals(file, node.key!!.raw)
        assertEquals("Songs", tree.path(node, tree.root))
        assertTrue(tree.isInside(node, "ROOTROOT"))
    }

    @Test
    fun solvesTheCalculationMegaAsksFor() {
        val token = Mega.encode(ByteArray(48) { it.toByte() })
        val answer = Mega.solve("1:255:1700000000:$token").split(':')
        assertEquals(listOf("1", token), answer.take(2))
        val data = Mega.decode(answer[2]) + ByteArray(262_144 * 48) { (it % 48).toByte() }
        val value = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(data)).int.toLong() and 0xFFFFFFFFL
        assertTrue(value <= 127L shl 24)
    }

    @Test
    fun knowsGoogleDriveLinks() {
        val id = "1AbCdEfGhIjKlMnOpQrStUvWxYz012345"
        fun kind(url: String) = GoogleDrive.parse(url)?.takeIf { it.id == id }?.kind
        assertEquals(GoogleDrive.Kind.FILE, kind("https://drive.google.com/file/d/$id/view?usp=sharing"))
        assertEquals(GoogleDrive.Kind.FILE, kind("https://drive.google.com/uc?export=download&id=$id"))
        assertEquals(GoogleDrive.Kind.FILE, kind("https://drive.google.com/open?id=$id"))
        assertEquals(GoogleDrive.Kind.FOLDER, kind("https://drive.google.com/drive/folders/$id?usp=sharing"))
        assertEquals(GoogleDrive.Kind.FOLDER, kind("https://drive.google.com/drive/u/0/folders/$id"))
        assertEquals(GoogleDrive.Kind.SPREADSHEETS, kind("https://docs.google.com/spreadsheets/d/$id/edit#gid=0"))
        assertEquals("0-key", GoogleDrive.parse("https://drive.google.com/file/d/$id/view?resourcekey=0-key")!!.resourceKey)
        assertNull(GoogleDrive.parse("https://drive.google.com/drive/my-drive"))
    }

    @Test
    fun readsGoogleDriveFolders() {
        val page = """
            <div class="flip-entries"><div class="flip-entry" id="entry-1a" tabindex="0" role="link"><div class="flip-entry-info">
            <a href="https://drive.google.com/file/d/1aaaaaaaaaaaaaaa/view?usp=drive_web" target="_blank"><div class="flip-entry-visual"></div>
            <div class="flip-entry-title">Maths &amp; more.pdf</div></a></div></div>
            <div class="flip-entry" id="entry-2b" tabindex="0" role="link"><a href="https://drive.google.com/drive/folders/2bbbbbbbbbbbbbbb"><div class="flip-entry-title">Class 9</div></a></div></div>
        """
        assertEquals(
            listOf("https://drive.google.com/file/d/1aaaaaaaaaaaaaaa/view?usp=drive_web" to "Maths & more.pdf", "https://drive.google.com/drive/folders/2bbbbbbbbbbbbbbb" to "Class 9"),
            GoogleDrive.entries(page)
        )
    }

    @Test
    fun knowsTeraBoxLinks() {
        assertEquals("AbC_dEf-9", TeraBox.code("https://www.terabox.com/s/1AbC_dEf-9"))
        assertEquals("AbC_dEf-9", TeraBox.code("https://1024terabox.com/sharing/link?surl=AbC_dEf-9&x=1"))
        assertEquals("AbC_dEf-9", TeraBox.code("https://teraboxapp.com/wap/share/filelist?surl=AbC_dEf-9"))
        assertNull(TeraBox.code("https://terabox.com.evil.example/s/1AbC_dEf-9"))
        assertNull(TeraBox.code("https://www.terabox.com/main"))
    }

    @Test
    fun knowsTorrentLinks() {
        val magnet = "magnet:?xt=urn:btih:DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C&dn=Big+Buck+Bunny"
        assertTrue(Torrents.handles(magnet))
        assertTrue(Torrents.handles("https://a.example/ubuntu.iso.torrent?x=1"))
        assertFalse(Torrents.handles("https://a.example/torrent"))
        assertFalse(Torrents.handles("magnet:?dn=nothing"))
        assertEquals(magnet, Format.normalizeUrl(" $magnet "))
        assertEquals(listOf(magnet), Batch.links("take this $magnet please"))
    }
}

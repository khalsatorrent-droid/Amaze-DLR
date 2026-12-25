package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.network.NetworkClients
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Asks the real sites. Only runs with REAL_LINKS=1, because the links belong to others and may
 * disappear, and the sites may refuse the computers of a data center. The outcome goes to
 * app/build/real-links.txt.
 */
class RealLinksTest {
    private val report = File("build/real-links.txt")

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getenv("REAL_LINKS") == "1")

    private fun tell(text: String) {
        report.parentFile?.mkdirs()
        report.appendText(text + "\n")
    }

    private fun load(source: SiteSource.File, range: String? = null): ByteArray {
        val request = Request.Builder().url(source.url)
        source.headers.forEach { (name, value) -> request.header(name, value) }
        range?.let { request.header("Range", it) }
        return NetworkClients.directDownloadClient().newCall(request.build()).execute().use { response ->
            tell("  ${response.code} ${response.header("Content-Range")} ${response.header("Content-Disposition")}")
            response.body!!.bytes()
        }
    }

    @Test
    fun megaFile() {
        for (url in listOf(
            "https://mega.nz/file/W0UAgJaK#XOYyTETrIy8daz3_dw3fdh6Hh8EFEdrnbyoop1r9R6g",
            "https://mega.nz/file/vJ9EBJBC#vA1XpbngXcnN7lqXEWGQFPDc5ZlG6yltCHwGN-0O2LQ"
        )) {
            val choice = runCatching { Mega.offer(url) }.onFailure { tell("MEGA $url: $it") }.getOrNull()?.choices?.single() ?: continue
            tell("MEGA file: ${choice.label} ${choice.bytes}")
            if (choice.bytes > 30_000_000) continue
            val source = Mega.open(url, choice.request.choice) as SiteSource.File
            val sent = load(source)
            assertEquals(choice.bytes, sent.size.toLong())
            checkMac(Mega.decode(url.substringAfter('#')), source.key!!, sent)
            // From the middle, as the lanes do it.
            val part = load(source, "bytes=100-299")
            val whole = source.key.decrypt(ByteBuffer.wrap(sent), 0)
            val middle = source.key.decrypt(ByteBuffer.wrap(part), 100)
            assertEquals(200, middle.remaining())
            for (i in 0 until 200) assertEquals(whole.get(100 + i), middle.get(i))
            tell("  decrypted and verified")
        }
    }

    @Test
    fun megaFolder() {
        for (url in listOf("https://mega.nz/folder/e4diDZ7T#iJnegBO_m6OXBQp27lHCrg", "https://mega.nz/#F!WlVl1CbZ!M3wmhwZDENMNUJoBsdzFng")) {
            val offer = runCatching { Mega.offer(url) }.onFailure { tell("MEGA folder $url: $it") }.getOrNull() ?: continue
            tell("MEGA folder: ${offer.title}, ${offer.detail}: " + offer.choices.take(8).joinToString { "${it.label} (${it.detail})" })
            val choice = offer.choices.filter { it.bytes in 1..5_000_000 }.minByOrNull { it.bytes } ?: continue
            val source = Mega.open(url, choice.request.choice) as SiteSource.File
            checkMac(Mega.decode(choice.request.choice.substringAfter(':')), source.key!!, load(source))
            tell("  ${choice.label} decrypted and verified")
        }
    }

    /** MEGA keeps a checksum of the plain file in the key. */
    private fun checkMac(raw: ByteArray, key: FileKey, sent: ByteArray) {
        val plain = key.decrypt(ByteBuffer.wrap(sent), 0).let { ByteArray(it.remaining()).also(it::get) }
        val node = Mega.NodeKey(raw)
        fun mac(data: ByteArray, iv: ByteArray): ByteArray = Cipher.getInstance("AES/CBC/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(node.aes, "AES"), IvParameterSpec(iv))
            doFinal(data).let { it.copyOfRange(it.size - 16, it.size) }
        }
        var total = ByteArray(16)
        var from = 0
        var size = 131_072
        while (from < plain.size) {
            val to = minOf(from + size, plain.size)
            val chunk = plain.copyOfRange(from, to).let { it.copyOf((it.size + 15) / 16 * 16) }
            total = mac(mac(chunk, node.nonce + node.nonce), total)
            from = to
            if (size < 1_048_576) size += 131_072
        }
        val short = ByteArray(8) { i -> (total[i % 4 + if (i < 4) 0 else 8].toInt() xor total[i % 4 + if (i < 4) 4 else 12].toInt()).toByte() }
        assertEquals(raw.copyOfRange(24, 32).toList(), short.toList())
    }

    @Test
    fun googleDrive() {
        for (url in listOf(
            "https://drive.google.com/file/d/1zS602isF858uCEqbG-JO6r-Lblgo_lm0/view",
            "https://drive.google.com/uc?id=1l_5RK28JRL19wpT22B-DY9We3TVXnnQQ",
            "https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit"
        )) {
            val offer = runCatching { GoogleDrive.offer(url) }.onFailure { tell("Drive $url: $it") }.getOrNull() ?: continue
            val choice = offer.choices.single()
            tell("Drive: ${choice.label} ${choice.bytes}")
            val source = GoogleDrive.open(url, choice.request.choice) as SiteSource.File
            val start = load(source, "bytes=0-1023")
            tell("  first bytes: " + start.take(16).joinToString(" ") { "%02x".format(it) } + " (${start.size})")
        }
        val folder = runCatching { GoogleDrive.offer("https://drive.google.com/drive/folders/15uNXeRBIhVvZJIhL4yTw4IsStMhUaaxl") }.onFailure { tell("Drive folder: $it") }.getOrNull() ?: return
        tell("Drive folder: ${folder.title}, ${folder.detail}")
        for (choice in listOf(folder.choices.first(), folder.choices.last())) {
            runCatching {
                val source = GoogleDrive.open(choice.request.url, choice.request.choice) as SiteSource.File
                tell("  ${choice.label}: " + load(source).toString(Charsets.UTF_8).take(40).trim())
            }.onFailure { tell("  ${choice.label}: $it") }
        }
    }

    @Test
    fun youTube() {
        for (url in listOf("https://www.youtube.com/watch?v=jNQXAC9IVRw", "https://www.youtube.com/watch?v=aqz-KE-bpKQ")) {
            val offer = runCatching { YouTube.offer(url) }.onFailure { tell("YouTube: $it") }.getOrNull() ?: continue
            tell("YouTube: ${offer.title}, ${offer.detail}: " + offer.choices.joinToString { "${it.label} (${it.detail})" })
        }
    }
}

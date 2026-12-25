package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.network.HttpStatusException
import com.khalsatorrent.amazedlr.network.NetworkClients
import com.khalsatorrent.amazedlr.stream.StreamRefused
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MEGA links. The files are encrypted and the key is only in the link, behind the "#" that
 * is never sent to a server. MEGA limits how much an address may download for free; the app
 * respects that and downloads directly, without proxies.
 */
object Mega : Site {
    override val id = "mega"
    override val label = "MEGA"

    internal data class Link(val folder: Boolean, val id: String, val key: String, val node: String? = null)

    private val file = Regex("""https?://(?:www\.)?mega(?:\.co)?\.(?:nz|io)/(?:file/([\w-]{8})#|#!([\w-]{8})!)([\w-]{43})""")
    private val folder = Regex("""https?://(?:www\.)?mega(?:\.co)?\.(?:nz|io)/(?:folder/([\w-]{8})#|#F!([\w-]{8})!)([\w-]{22})(?:(?:/file/|/folder/|!)([\w-]{8}))?""")

    internal fun parse(url: String): Link? {
        file.find(url)?.destructured?.let { (new, old, key) -> return Link(false, new.ifEmpty { old }, key) }
        folder.find(url)?.destructured?.let { (new, old, key, node) -> return Link(true, new.ifEmpty { old }, key, node.ifEmpty { null }) }
        return null
    }

    override fun handles(url: String) = parse(url) != null

    override fun offer(url: String): SiteOffer {
        val link = parse(url)!!
        if (!link.folder) {
            val key = NodeKey(decode(link.key))
            val answer = ask("""{"a":"g","g":1,"ssl":2,"p":"${link.id}"}""")
            val bytes = answer.number("s")
            val name = name(answer.text("at"), key) ?: "MEGA file"
            return SiteOffer(name, "One file", listOf(SiteChoice(name, Format.formatBytes(bytes), request(url, "", name, bytes), bytes)))
        }
        val tree = tree(link)
        // A link may point at one file or folder inside a shared folder.
        val start = link.node ?: tree.root
        val files = tree.nodes.values.filter { !it.isFolder && (start == tree.root || it.id == start || tree.isInside(it, start)) }
        if (files.isEmpty()) throw StreamRefused("This MEGA folder is empty")
        return SiteOffer(
            title = tree.nodes[start]?.name ?: "MEGA folder",
            detail = filesText(files.size),
            choices = files.map { node ->
                val place = tree.path(node, start)
                SiteChoice(node.name, listOf(Format.formatBytes(node.bytes), place).filter(String::isNotEmpty).joinToString(" · "), request(url, "${node.id}:${encode(node.key!!.raw)}", node.name, node.bytes), node.bytes)
            }.sortedBy { it.detail.substringAfter(" · ", "") + "/" + it.label.lowercase() },
            pickMany = true
        )
    }

    override fun open(url: String, choice: String): SiteSource {
        val link = parse(url) ?: throw StreamRefused("This is not a complete MEGA link")
        val (node, raw) = when {
            choice.isNotEmpty() -> choice.substringBefore(':') to decode(choice.substringAfter(':'))
            link.folder -> throw StreamRefused("Open this folder link by itself to choose its files")
            else -> link.id to decode(link.key)
        }
        val answer = if (link.folder) ask("""{"a":"g","g":1,"ssl":2,"n":"$node"}""", link.id) else ask("""{"a":"g","g":1,"ssl":2,"p":"$node"}""")
        val key = NodeKey(raw)
        val address = answer.text("g") ?: throw limit()
        return SiteSource.File(address, key = FileKey(key.aes, key.nonce), directOnly = true)
    }

    private fun request(url: String, choice: String, name: String, bytes: Long) =
        DownloadRequest(url, fileName = name, bytes = bytes, site = id, choice = choice)

    private fun limit() = StreamRefused("MEGA's free download limit is used up. It opens again after some hours.")

    // ---------------------------------------------------------------- keys

    /** The key of a file is folded together with its checksum. */
    internal class NodeKey(val raw: ByteArray) {
        init {
            if (raw.size != 32) throw StreamRefused("This is not a complete MEGA link")
        }

        val aes = ByteArray(16) { (raw[it].toInt() xor raw[it + 16].toInt()).toByte() }
        val nonce: ByteArray = raw.copyOfRange(16, 24)
    }

    internal fun decode(text: String): ByteArray = try {
        Base64.getUrlDecoder().decode(text.trimEnd('='))
    } catch (_: IllegalArgumentException) {
        throw StreamRefused("This is not a complete MEGA link")
    }

    internal fun encode(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    private fun name(attributes: String?, aes: ByteArray): String? = runCatching {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), IvParameterSpec(ByteArray(16)))
        val text = cipher.doFinal(decode(attributes!!)).toString(Charsets.UTF_8).trimEnd('\u0000')
        if (!text.startsWith("MEGA{")) return null
        (Json.parseToJsonElement(text.removePrefix("MEGA")) as JsonObject).text("n")?.let(Format::sanitizeFileName)
    }.getOrNull()

    internal fun name(attributes: String?, key: NodeKey): String? = name(attributes, key.aes)

    // ---------------------------------------------------------------- folders

    internal class Node(val id: String, val parent: String, val isFolder: Boolean, val name: String, val bytes: Long, val key: NodeKey?)

    internal class Tree(val root: String, val nodes: Map<String, Node>) {
        fun isInside(node: Node, folder: String): Boolean = generateSequence(nodes[node.parent]) { nodes[it.parent] }.take(50).any { it.id == folder }

        /** Folders between [node] and [start]. */
        fun path(node: Node, start: String): String =
            generateSequence(nodes[node.parent]) { nodes[it.parent] }.take(50).takeWhile { it.id != start }.map { it.name }.toList().reversed().joinToString("/")
    }

    private fun tree(link: Link): Tree = readTree(ask("""{"a":"f","c":1,"ca":1,"r":1}""", link.id), decode(link.key))

    internal fun readTree(answer: JsonObject, folderKey: ByteArray): Tree {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(folderKey, "AES"))
        val list = answer["f"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
        val nodes = list.mapNotNull { entry ->
            val isFolder = entry.number("t") == 1L
            if (!isFolder && entry.number("t") != 0L) return@mapNotNull null
            // "owner:key", several of them separated by "/" when a folder is shared more than once.
            val keys = entry.text("k").orEmpty().split('/').mapNotNull { part ->
                runCatching { cipher.doFinal(decode(part.substringAfter(':'))) }.getOrNull()?.takeIf { it.size == if (isFolder) 16 else 32 }
            }
            val named = keys.firstNotNullOfOrNull { raw -> name(entry.text("a"), if (isFolder) raw else NodeKey(raw).aes)?.let { raw to it } }
            val (raw, name) = named ?: return@mapNotNull null
            Node(entry.text("h").orEmpty(), entry.text("p").orEmpty(), isFolder, name, entry.number("s"), if (isFolder) null else NodeKey(raw))
        }.associateBy { it.id }
        return Tree(list.firstOrNull()?.text("h").orEmpty(), nodes)
    }

    // ---------------------------------------------------------------- the service

    private val sequence = AtomicLong(System.nanoTime() and 0xFFFFFF)

    private fun ask(command: String, folder: String? = null): JsonObject {
        val url = "https://g.api.mega.co.nz/cs?id=${sequence.incrementAndGet()}" + if (folder != null) "&n=$folder" else ""
        var proof: String? = null
        repeat(4) { attempt ->
            val request = Request.Builder().url(url).post("[$command]".toRequestBody("application/json".toMediaType()))
            proof?.let { request.header("X-Hashcash", it) }
            val answer = NetworkClients.listClient().newCall(request.build()).execute().use { response ->
                if (response.code == 402) {
                    // MEGA asks for a small calculation before it answers.
                    proof = solve(response.header("X-Hashcash") ?: throw HttpStatusException(402))
                    return@use null
                }
                if (response.code == 509) throw limit()
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                Json.parseToJsonElement(response.body?.string().orEmpty())
            } ?: return@repeat
            val first: JsonElement? = if (answer is JsonArray) answer.firstOrNull() else answer
            if (first is JsonObject) {
                first["e"]?.jsonPrimitive?.longOrNull?.takeIf { it != 0L }?.let { throw problem(it) }
                return first
            }
            val code = (first as? JsonPrimitive)?.longOrNull ?: throw IOException("MEGA gave no answer")
            // -3 means "ask again".
            if (code != -3L) throw problem(code)
            Thread.sleep(700L shl attempt)
        }
        throw IOException("MEGA is busy")
    }

    private fun problem(code: Long): IOException = when (code.toInt()) {
        -9 -> StreamRefused("This file no longer exists on MEGA")
        -16 -> StreamRefused("MEGA has blocked this file or its owner's account")
        -14 -> StreamRefused("The key in this link is wrong")
        -17, -24, -6 -> limit()
        -18, -4, -3 -> IOException("MEGA is busy")
        else -> StreamRefused("MEGA refused this link (code $code)")
    }

    /** "1:difficulty:time:token": finds a number that makes the checksum of the repeated token small enough. */
    internal fun solve(challenge: String): String {
        val parts = challenge.split(':')
        val difficulty = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..255 } ?: throw IOException("MEGA is busy")
        val token = parts.getOrNull(3) ?: throw IOException("MEGA is busy")
        val limit = ((((difficulty and 63) shl 1) + 1).toLong() shl ((difficulty shr 6) * 7 + 3))
        val piece = decode(token)
        val data = ByteArray(4 + 262_144 * piece.size)
        for (i in 0 until 262_144) piece.copyInto(data, 4 + i * piece.size)
        val digest = MessageDigest.getInstance("SHA-256")
        val end = System.nanoTime() + 60_000_000_000L
        while (System.nanoTime() < end) {
            val value = ByteBuffer.wrap(digest.digest(data)).int.toLong() and 0xFFFFFFFFL
            if (value <= limit) return "1:$token:${encode(data.copyOf(4))}"
            for (i in 0 until 4) if (++data[i] != 0.toByte()) break
        }
        throw IOException("MEGA is busy")
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.number(name: String): Long = (this[name] as? JsonPrimitive)?.longOrNull ?: 0L
}

package com.khalsatorrent.amazedlr.torrent

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.sites.Site
import com.khalsatorrent.amazedlr.sites.SiteChoice
import com.khalsatorrent.amazedlr.sites.SiteOffer
import com.khalsatorrent.amazedlr.sites.SiteSource
import com.khalsatorrent.amazedlr.sites.SiteWeb
import com.khalsatorrent.amazedlr.stream.StreamRefused
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.IOException

/** Magnet links and .torrent files. The description of each torrent is kept until the app forgets it. */
object Torrents : Site {
    override val id = "torrent"
    override val label = "Torrent"

    /** Set when the app starts. */
    @Volatile
    var folder: File? = null

    override fun handles(url: String): Boolean =
        url.startsWith("magnet:?", ignoreCase = true) && "xt=urn:bt" in url.lowercase() ||
            url.startsWith(LOCAL) ||
            url.startsWith("http", ignoreCase = true) && url.substringBefore('?').substringBefore('#').endsWith(".torrent", ignoreCase = true)

    override fun offer(url: String): SiteOffer {
        val data = describe(url)
        val info = read(data)
        val hash = keep(data, info)
        val files = info.files()
        val indices = (0 until files.numFiles()).filterNot(files::padFileAt)
        if (indices.isEmpty()) throw StreamRefused("This torrent is empty")
        val name = Format.fileNameFromTitle(info.name())
        val choices = indices.map { index ->
            val path = files.filePath(index).replace('\\', '/')
            val bytes = files.fileSize(index)
            val place = path.substringBeforeLast('/', "").substringAfter('/', "")
            SiteChoice(path.substringAfterLast('/'), listOf(Format.formatBytes(bytes), place).filter(String::isNotEmpty).joinToString(" · "), DownloadRequest(url), bytes)
        }
        return SiteOffer(
            title = info.name(),
            detail = "${choices.size} ${if (choices.size == 1) "file" else "files"} · while it downloads, others get parts of it from you",
            choices = choices,
            pickMany = true,
            combine = { chosen ->
                val bytes = chosen.sumOf { choices[it].bytes }
                val single = chosen.size == 1
                DownloadRequest(
                    url, fileName = if (single) choices[chosen.first()].label else name, bytes = bytes, site = id,
                    choice = "$hash|" + if (chosen.size == choices.size) "" else chosen.joinToString(",") { indices[it].toString() }
                )
            }
        )
    }

    override fun open(url: String, choice: String): SiteSource {
        val saved = File(home(), choice.substringBefore('|') + ".torrent").takeIf { choice.isNotEmpty() && it.isFile }
        val data = saved?.readBytes() ?: describe(url).also { keep(it, read(it)) }
        return SiteSource.Torrent(data, choice.substringAfter('|', "").split(',').mapNotNull(String::toIntOrNull).toSet())
    }

    /** Takes over a .torrent file from another app and returns a link for it. */
    fun import(data: ByteArray): String = LOCAL + keep(data, read(data))

    private fun home() = (folder ?: throw IOException("Torrents are not ready")).apply { mkdirs() }

    private fun keep(data: ByteArray, info: TorrentInfo): String {
        val hash = info.infoHash().toHex()
        File(home(), "$hash.torrent").writeBytes(data)
        return hash
    }

    internal fun read(data: ByteArray): TorrentInfo = try {
        TorrentInfo(data)
    } catch (_: IllegalArgumentException) {
        throw StreamRefused("This is not a torrent file")
    } catch (e: LinkageError) {
        throw StreamRefused("Torrents do not work on this phone (${e.javaClass.simpleName})")
    }

    private fun describe(url: String): ByteArray = when {
        url.startsWith(LOCAL) -> File(home(), url.removePrefix(LOCAL).filter(Char::isLetterOrDigit) + ".torrent").takeIf(File::isFile)?.readBytes()
            ?: throw StreamRefused("The description of this torrent is gone. Open the .torrent file again.")
        url.startsWith("http", ignoreCase = true) -> SiteWeb.bytes(url)
        else -> {
            // A magnet link only names the torrent. Others who have it tell what is in it.
            val session = TorrentSession.acquire()
            try {
                session.fetchMagnet(url, MAGNET_SECONDS, File(home(), "tmp").apply { mkdirs() })
                    ?: throw StreamRefused("Nobody who has this torrent answered. Try again later.")
            } catch (_: IllegalArgumentException) {
                throw StreamRefused("This is not a complete magnet link")
            } finally {
                TorrentSession.release()
            }
        }
    }

    private const val LOCAL = "torrent:"
    private const val MAGNET_SECONDS = 90
}

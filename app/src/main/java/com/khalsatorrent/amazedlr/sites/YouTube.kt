package com.khalsatorrent.amazedlr.sites

import android.os.Build
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.network.NetworkClients
import com.khalsatorrent.amazedlr.stream.Container
import com.khalsatorrent.amazedlr.stream.StreamQuality
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.khalsatorrent.amazedlr.stream.TrackSource
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.net.URI

/**
 * YouTube videos, read with the NewPipe Extractor (GPL-3.0-or-later). YouTube sends picture
 * and sound separately in everything but the lowest quality.
 */
object YouTube : Site {
    override val id = "youtube"
    override val label = "YouTube"
    override val headers = mapOf("User-Agent" to AGENT)

    override fun handles(url: String): Boolean {
        val address = runCatching { URI(url) }.getOrNull() ?: return false
        val host = address.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.")?.removePrefix("music.") ?: return false
        val path = address.path.orEmpty()
        return when (host) {
            "youtu.be" -> path.length > 5
            "youtube.com", "youtube-nocookie.com" ->
                path == "/playlist" && address.rawQuery.orEmpty().split('&').any { it.startsWith("list=") } || path == "/watch" && address.rawQuery.orEmpty().split('&').any { it.startsWith("v=") } ||
                    listOf("/shorts/", "/embed/", "/live/", "/v/").any { path.startsWith(it) && path.length > it.length }
            else -> false
        }
    }

    private fun isPlaylist(url: String) = runCatching { URI(url).path }.getOrNull() == "/playlist"
    /**
     * The plain link of the one video. Links that YouTube makes while playing a mix or a list
     * name both, and the library then takes them for the list and refuses them.
     */
    internal fun videoLink(url: String): String {
        val address = runCatching { URI(url) }.getOrNull() ?: return url
        val named = address.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
        val id = named ?: address.path.orEmpty().trimEnd('/').substringAfterLast('/')
        return if (ID.matches(id)) "https://www.youtube.com/watch?v=$id" else url
    }

    override fun offer(url: String): SiteOffer {
        if (isPlaylist(url)) return playlist(url)
        return orElse({ offerHere(url) }) { it.offer(videoLink(url)) }
    }

    /** Runs [here], and asks yt-dlp when YouTube has changed something the library does not know. */
    private fun <T> orElse(here: () -> T, there: (VideoSite) -> T): T = try {
        here()
    } catch (problem: Unknown) {
        AppLog.log { "youtube: ${problem.message?.take(160)}" }
        there(VideoSites.youTube)
    }

    /** YouTube did not answer the library the way it should. */
    private class Unknown(message: String) : StreamRefused(message)

    private fun offerHere(url: String): SiteOffer {
        val info = read(url)
        val name = Format.fileNameFromTitle(info.name.take(100))
        val sound = sound(info)
        val videos = videos(info, sound).map { (choice, quality, video) ->
            val bytes = size(quality)
            SiteChoice(
                label = quality.label + if ((video?.fps ?: 0) > 30) " · ${video!!.fps} fps" else "",
                detail = quality.container.extension.uppercase() + if (bytes > 0L) " · ${Format.formatBytes(bytes)}" else "",
                request = request(url, choice, "$name.${quality.container.extension}", bytes),
                bytes = bytes
            )
        }
        val audio = sound[Container.MP4]?.let { best ->
            val bytes = length(best)
            SiteChoice("Sound only", "M4A" + if (bytes > 0L) " · ${Format.formatBytes(bytes)}" else "", request(url, SOUND, "$name.m4a", bytes), bytes)
        }
        val texts = info.subtitles.filter { it.isUrl && !it.isAutoGenerated }.distinctBy { it.languageTag }.map { text ->
            SiteChoice("Subtitles · ${text.displayLanguageName}", text.extension.uppercase(), request(url, "$TEXT${text.languageTag}", "$name.${text.languageTag}.${text.extension}", -1L))
        }
        val choices = videos + listOfNotNull(audio) + texts
        if (choices.isEmpty()) throw Unknown("YouTube did not offer this video in a form that can be saved")
        val length = if (info.duration > 0) " · ${Format.formatEta(info.duration)}" else ""
        return SiteOffer(info.name, info.uploaderName.orEmpty() + length, choices)
    }

    private fun playlist(url: String): SiteOffer {
        start()
        return understand {
            val list = PlaylistInfo.getInfo(ServiceList.YouTube, url)
            val videos = ArrayList(list.relatedItems)
            var next = list.nextPage
            while (Page.isValid(next) && videos.size < MAX_VIDEOS) {
                val more = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next)
                if (more.items.isEmpty()) break
                videos.addAll(more.items)
                next = more.nextPage
            }
            if (videos.isEmpty()) throw StreamRefused("This playlist is empty or private")
            val choices = videos.take(MAX_VIDEOS).map { video ->
                SiteChoice(video.name, if (video.duration > 0) Format.formatEta(video.duration) else "", request(video.url, "$DEFAULT_HEIGHT:mp4", Format.fileNameFromTitle(video.name.take(100)) + ".mp4", -1L))
            }
            SiteOffer(list.name, "${choices.size} videos, saved in up to ${DEFAULT_HEIGHT}p", choices, pickMany = true)
        }
    }

    override fun open(url: String, choice: String): SiteSource = orElse({ openHere(url, choice) }) { it.open(videoLink(url), choice) }

    private fun openHere(url: String, choice: String): SiteSource {
        if (!choice.startsWith(TEXT)) return SiteSource.Video(quality(url, choice))
        val text = read(url).subtitles.firstOrNull { it.isUrl && !it.isAutoGenerated && it.languageTag == choice.removePrefix(TEXT) }
            ?: throw StreamRefused("These subtitles are no longer there")
        return SiteSource.File(text.content, directOnly = true)
    }

    private fun quality(url: String, choice: String): StreamQuality {
        val info = read(url)
        val sound = sound(info)
        if (choice == SOUND) {
            val best = sound[Container.MP4] ?: throw StreamRefused("This video has no sound that can be saved")
            return StreamQuality(0, 0L, listOf(track(best)), info.duration.toDouble(), Container.M4A)
        }
        val list = videos(info, sound)
        val wanted = choice.substringBefore(':').toIntOrNull() ?: DEFAULT_HEIGHT
        // The very same, or the best one that is not larger, or whatever there is.
        return (list.firstOrNull { it.choice == choice } ?: list.firstOrNull { it.quality.height in 1..wanted } ?: list.lastOrNull())?.quality
            ?: throw Unknown("YouTube did not offer this video in a form that can be saved")
    }

    private data class Video(val choice: String, val quality: StreamQuality, val stream: VideoStream?)

    /** One entry per picture height, best first. */
    private fun videos(info: StreamInfo, sound: Map<Container, AudioStream>): List<Video> {
        val separate = info.videoOnlyStreams.filter(::usable).mapNotNull { video ->
            val container = containerOf(video) ?: return@mapNotNull null
            val voice = sound[container] ?: return@mapNotNull null
            Video(
                "${video.height}:${container.extension}",
                StreamQuality(video.height, video.bitrate.toLong(), listOf(track(video), track(voice)), info.duration.toDouble(), container), video
            )
        }
        val together = info.videoStreams.filter(::usable).filter { it.format == MediaFormat.MPEG_4 }.map { video ->
            Video("${video.height}:mp4", StreamQuality(video.height, video.bitrate.toLong(), listOf(track(video)), info.duration.toDouble()), video)
        }
        // MP4 plays everywhere, so it goes before WebM of the same height.
        return (separate + together).filter { it.quality.height > 0 }
            .sortedWith(compareByDescending<Video> { it.quality.height }.thenBy { it.quality.container }.thenByDescending { it.quality.bandwidth })
            .distinctBy { it.quality.height }
    }

    /** The best sound for each kind of file, in the language the video was made in. */
    private fun sound(info: StreamInfo): Map<Container, AudioStream> = info.audioStreams.filter(::usable)
        .groupBy { if (it.format == MediaFormat.M4A) Container.MP4 else if (it.format == MediaFormat.WEBMA || it.format == MediaFormat.WEBMA_OPUS) Container.WEBM else null }
        .mapNotNull { (container, list) ->
            val own = list.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { list }
            container?.let { it to own.maxBy { sound -> sound.averageBitrate } }
        }.toMap()

    private fun containerOf(video: VideoStream): Container? {
        val codec = video.codec.orEmpty()
        return when {
            video.format == MediaFormat.WEBM && codec.startsWith("vp") -> Container.WEBM
            video.format != MediaFormat.MPEG_4 -> null
            // Android can put AV1 into MP4 files since version 14.
            codec.startsWith("av01") -> Container.MP4.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
            else -> Container.MP4
        }
    }

    private fun usable(stream: Stream) = stream.isUrl && stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP

    private fun length(stream: Stream): Long = stream.itagItem?.contentLength ?: -1L

    private fun track(stream: Stream) = TrackSource.File(stream.content, length(stream))

    private fun size(quality: StreamQuality): Long =
        quality.tracks.filterIsInstance<TrackSource.File>().map { it.bytes }.takeIf { list -> list.all { it > 0L } }?.sum() ?: -1L

    private fun request(url: String, choice: String, name: String, bytes: Long) =
        DownloadRequest(url, fileName = name, bytes = bytes, site = id, choice = choice)

    private fun read(url: String): StreamInfo {
        start()
        val info = understand { StreamInfo.getInfo(ServiceList.YouTube, videoLink(url)) }
        if (info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM) {
            throw StreamRefused("This is a live broadcast. It can be saved once it has ended.")
        }
        return info
    }

    /** Turns the library's many kinds of errors into what the user can do about them. */
    private fun <T> understand(ask: () -> T): T {
        try {
            return ask()
        } catch (_: AgeRestrictedContentException) {
            throw StreamRefused("YouTube only shows this video to adults who are logged in")
        } catch (_: SignInConfirmNotBotException) {
            throw Unknown("YouTube is not answering this connection at the moment. Try later, or on another network.")
        } catch (_: ReCaptchaException) {
            throw Unknown("YouTube is not answering this connection at the moment. Try later, or on another network.")
        } catch (_: PrivateContentException) {
            throw StreamRefused("This video is private")
        } catch (_: PaidContentException) {
            throw StreamRefused("This video has to be paid for")
        } catch (_: YoutubeMusicPremiumContentException) {
            throw StreamRefused("This song is only for YouTube Music Premium")
        } catch (_: GeographicRestrictionException) {
            throw StreamRefused("This video is not available in your country")
        } catch (e: ContentNotAvailableException) {
            throw StreamRefused(e.message ?: "This video is not available")
        } catch (e: ExtractionException) {
            throw Unknown("YouTube has changed something this version does not know yet. An update of the app should fix it. (${e.message?.take(80)})")
        }
    }

    private var started = false

    @Synchronized
    private fun start() {
        if (started) return
        NewPipe.init(Web)
        started = true
    }

    /** Lets the extractor use the app's connections. */
    private object Web : Downloader() {
        override fun execute(request: Request): Response {
            val data = request.dataToSend()
            val builder = okhttp3.Request.Builder().url(request.url())
                .method(request.httpMethod(), data?.toRequestBody(null))
                .header("User-Agent", AGENT)
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            return NetworkClients.listClient().newCall(builder.build()).execute().use { response ->
                if (response.code == 429) throw ReCaptchaException("Too many requests", request.url())
                Response(response.code, response.message, response.headers.toMultimap(), response.body?.string(), response.request.url.toString())
            }
        }
    }

    private const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private val ID = Regex("[\\w-]{11}")
    private const val SOUND = "sound"
    private const val TEXT = "text:"
    private const val MAX_VIDEOS = 500
    private const val DEFAULT_HEIGHT = 1080
}

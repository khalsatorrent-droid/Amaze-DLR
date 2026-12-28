package com.khalsatorrent.amazedlr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatTest {

    @Test
    fun normalizeUrl_extractsLinkFromSharedTextAndStripsPunctuation() {
        assertEquals(
            "https://example.com/files/archive.zip?token=abc",
            Format.normalizeUrl("Look at this: https://example.com/files/archive.zip?token=abc).")
        )
        assertEquals(
            "http://proof.ovh.net/files/10Mb.dat",
            Format.normalizeUrl("  http://proof.ovh.net/files/10Mb.dat  ")
        )
    }

    @Test
    fun normalizeUrl_rejectsNonHttpAndGarbage() {
        assertNull(Format.normalizeUrl(""))
        assertNull(Format.normalizeUrl("not a link at all"))
        assertNull(Format.normalizeUrl("ftp://example.com/file.zip"))
        assertNull(Format.normalizeUrl("https://"))
    }

    @Test
    fun normalizeUrl_keepsBracketsThatBelongToTheLink() {
        assertEquals("https://a.example/Foo_(bar)", Format.normalizeUrl("https://a.example/Foo_(bar)"))
        assertEquals("https://a.example/Foo_(bar)", Format.normalizeUrl("(see https://a.example/Foo_(bar))."))
        assertEquals("https://a.example/foo", Format.normalizeUrl("(https://a.example/foo)"))
    }

    @Test
    fun normalizeUrl_acceptsWhatBrowsersAccept() {
        assertEquals("https://my_bucket.s3.example.com/a.zip", Format.normalizeUrl("https://my_bucket.s3.example.com/a.zip"))
        assertEquals("https://a.example/a%5B1%5D%7Cb.zip?x=100%25", Format.normalizeUrl("https://a.example/a[1]|b.zip?x=100%"))
        assertEquals("https://a.example/a%20b.zip", Format.normalizeUrl("https://a.example/a%20b.zip"))
        assertEquals("https://me:secret@a.example:81/x", Format.normalizeUrl("https://me:secret@a.example:81/x"))
        assertEquals("http://[2001:db8::1]:8080/x", Format.normalizeUrl("http://[2001:db8::1]:8080/x"))
        assertNull(Format.normalizeUrl("https://a.example:port/x"))
        assertNull(Format.normalizeUrl("https:///x"))
    }

    @Test
    fun placeName_isReadable() {
        assertEquals("Phone/Films/New", Format.placeName("primary:Films/New"))
        assertEquals("Phone", Format.placeName("primary:"))
        assertEquals("SD card/Films", Format.placeName("1A2B-3C4D:Films"))
        assertEquals("Another folder", Format.placeName("12345"))
    }

    @Test
    fun sanitizeFileName_handlesEncodingTraversalAndReservedCharacters() {
        assertEquals("passwd", Format.sanitizeFileName("../../etc/passwd"))
        assertEquals("My Report (1).pdf", Format.sanitizeFileName("My%20Report%20%281%29.pdf"))
        assertEquals("a_b_c_d_e_f_g_h", Format.sanitizeFileName("a<b>c:d\"e|f?g*h"))
        assertEquals("download.bin", Format.sanitizeFileName("   "))
        assertEquals("download.bin", Format.sanitizeFileName(".."))
        assertEquals("photo.jpg", Format.sanitizeFileName("\"photo.jpg\""))
        assertTrue(Format.sanitizeFileName("a".repeat(300) + ".zip").length <= 120)
    }

    @Test
    fun parseContentDisposition_readsExtendedQuotedAndBareNames() {
        assertEquals(
            "My File.zip",
            Format.parseContentDisposition("attachment; filename*=UTF-8''My%20File.zip")
        )
        assertEquals(
            "report final.pdf",
            Format.parseContentDisposition("attachment; filename=\"report final.pdf\"; size=42")
        )
        assertEquals(
            "photo.jpg",
            Format.parseContentDisposition("inline; filename=photo.jpg")
        )
        assertNull(Format.parseContentDisposition(null))
        assertNull(Format.parseContentDisposition("inline"))
    }

    @Test
    fun parseContentRange_readsTotalsAndStarts() {
        assertEquals(104_857_600L, Format.parseContentRangeTotal("bytes 0-0/104857600"))
        assertEquals(123L, Format.parseContentRangeStart("bytes 123-456/1000"))
        assertEquals(0L, Format.parseContentRangeStart("bytes 0-65535/104857600"))
        assertNull(Format.parseContentRangeTotal("bytes 0-0/*"))
        assertNull(Format.parseContentRangeTotal("garbage"))
        assertNull(Format.parseContentRangeStart(null))
    }

    @Test
    fun mimeAndExtensionHelpers_coverCommonTypes() {
        assertEquals("video/mp4", Format.mimeFromExtension("movie.MP4"))
        assertEquals("video/x-matroska", Format.mimeFromExtension("clip.mkv"))
        assertEquals("application/octet-stream", Format.mimeFromExtension("blob.unknownext"))
        assertEquals("video/mp4", Format.cleanMimeType("Video/MP4; charset=binary"))
        assertNull(Format.cleanMimeType("not-a-mime"))
        assertEquals("movie.mp4", Format.ensureExtension("movie", "video/mp4"))
        assertEquals("movie.mkv", Format.ensureExtension("movie.mkv", "video/mp4"))
        assertEquals("mystery", Format.ensureExtension("mystery", "application/octet-stream"))
    }

    @Test
    fun formatters_areHumanReadable() {
        assertEquals("0 B", Format.formatBytes(0))
        assertEquals("1.5 KB", Format.formatBytes(1536))
        assertEquals("1.0 MB/s", Format.formatSpeed(1_048_576))
        assertEquals("2.0 Mbps", Format.formatMbps(2.0))
        assertEquals("8.0 Mbps", Format.formatMbps(8.0))
        assertEquals("500 Kbps", Format.formatMbps(0.5))
        assertEquals("1.0 Mbps", Format.formatMbps(1.0))
        assertEquals("45s", Format.formatEta(45))
        assertEquals("2m 05s", Format.formatEta(125))
        assertEquals("1h 01m", Format.formatEta(3661))
        assertEquals("1d 1h", Format.formatEta(90_061))
        assertEquals("—", Format.formatEta(0))
    }

    @Test
    fun chunkSize_isAlignedBoundedAndCoversWholeFile() {
        val total = 104_857_600L
        val chunk = Format.computeChunkSize(total, 8)
        assertEquals(262_144L, chunk)
        assertEquals(0L, chunk % Format.CHUNK_ALIGNMENT)
        assertTrue(chunk in Format.MIN_CHUNK_SIZE..Format.MAX_CHUNK_SIZE)

        val count = Format.chunkCount(total, chunk)
        assertEquals(400, count)
        assertEquals(total, Format.completedBytes((0 until count).toList(), chunk, total))

        val evenChunks = (0 until count).filter { it % 2 == 0 }
        val expected = evenChunks.sumOf { Format.chunkLength(it, chunk, total) }
        assertEquals(expected, Format.completedBytes(evenChunks, chunk, total))
        assertEquals(chunk, Format.chunkLength(0, chunk, total))
        assertEquals(0L, Format.chunkLength(count, chunk, total))
    }

    @Test
    fun chunkSize_usesAllLanesForSmallMultipartFiles() {
        val oneMiB = 1_048_576L
        val chunk16 = Format.computeChunkSize(oneMiB, 16)
        assertEquals(Format.MIN_CHUNK_SIZE, chunk16)
        assertEquals(16, Format.chunkCount(oneMiB, chunk16))

        val huge = 8L * 1024L * 1024L * 1024L
        assertEquals(Format.MAX_CHUNK_SIZE, Format.computeChunkSize(huge, 8))
        assertEquals(0L, Format.MAX_CHUNK_SIZE % Format.CHUNK_ALIGNMENT)
    }

    @Test
    fun fileKind_mapsExtensionsToBadges() {
        assertEquals(FileKind.VIDEO, Format.fileKind("movie.mkv"))
        assertEquals(FileKind.AUDIO, Format.fileKind("track.FLAC"))
        assertEquals(FileKind.ARCHIVE, Format.fileKind("bundle.tar.gz"))
        assertEquals(FileKind.IMAGE, Format.fileKind("cover.webp"))
        assertEquals(FileKind.APK, Format.fileKind("app.apk"))
        assertEquals(FileKind.DOCUMENT, Format.fileKind("manual.pdf"))
        assertEquals(FileKind.OTHER, Format.fileKind("mystery.bin"))
    }

    @Test
    fun urlParsing_handlesHosts() {
        assertEquals("example.com", Format.hostOf("https://www.example.com/a/b?c=d"))
        assertNotNull(Format.normalizeUrl("https://sub.domain.co.uk:8443/path/file.iso"))
    }

    @Test
    fun titlesKeepTheirSigns() {
        assertEquals("AC-DC + C++ 100% live.mp4", Format.fileNameFromTitle("AC/DC + C++ 100% live.mp4"))
        assertEquals("What_ Really_", Format.fileNameFromTitle("What? Really?"))
        assertEquals("a".repeat(116) + ".mp4", Format.fileNameFromTitle("a".repeat(150) + ".mp4"))
    }
}

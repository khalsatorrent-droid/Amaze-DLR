package com.khalsatorrent.amazedlr.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Test

class StreamCleanerTest {
    private val video = ByteArray(188 * 5) { if (it % 188 == 0) 0x47 else 1 }

    @Test
    fun removesThePictureInFrontOfVideoParts() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(60) { 0x47 }
        assertArrayEquals(video, StreamCleaner.clean(png + ByteArray(7) + video))
    }

    @Test
    fun removesTimeStampsInFrontOfSound() {
        val sound = byteArrayOf(0xFF.toByte(), 0xF1.toByte()) + ByteArray(30) { 3 }
        val tag = "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, 5) + ByteArray(5)
        assertArrayEquals(sound, StreamCleaner.clean(tag + sound))
    }

    @Test
    fun leavesEverythingElseAlone() {
        assertSame(video, StreamCleaner.clean(video))
        val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypiso5".toByteArray() + ByteArray(20)
        assertSame(mp4, StreamCleaner.clean(mp4))
    }
}

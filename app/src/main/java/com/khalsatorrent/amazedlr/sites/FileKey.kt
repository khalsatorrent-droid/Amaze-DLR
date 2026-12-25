package com.khalsatorrent.amazedlr.sites

import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypts a file that arrives in AES counter mode. Every byte can be decrypted on its own,
 * so the lanes can write their parts in any order. Safe to use from several threads.
 */
class FileKey(private val key: ByteArray, private val nonce: ByteArray) {
    init {
        require(key.size == 16 && nonce.size == 8)
    }

    /** Decrypts what is left in [data], which starts at [position] of the file. Leaves [data] unchanged. */
    fun decrypt(data: ByteBuffer, position: Long): ByteBuffer {
        val block = position / 16
        val skip = (position % 16).toInt()
        val counter = ByteBuffer.allocate(16).put(nonce).putLong(block).array()
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(counter))
        if (skip > 0) cipher.update(ByteArray(skip))
        val out = ByteBuffer.allocate(data.remaining() + 16)
        cipher.doFinal(data.duplicate(), out)
        out.flip()
        return out
    }
}

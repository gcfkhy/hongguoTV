package com.kadaliao.kaixinguo.model

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.*
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keys stay in Android Keystore, separate for sessions and offline media. */
internal object PrivateStorage {
    private const val ANDROID = "AndroidKeyStore"
    const val ACCOUNT = "duanju.account.v1"
    const val MEDIA = "duanju.media.v1"
    private fun store() = KeyStore.getInstance(ANDROID).apply { load(null) }

    @Synchronized
    fun key(alias: String): SecretKey {
        (store().getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    @Synchronized
    fun forget(alias: String) = store().deleteEntry(alias)

    fun seal(key: SecretKey, purpose: String, data: ByteArray, count: Int = data.size): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == 12)
        cipher.updateAAD(purpose.toByteArray())
        return cipher.iv + cipher.doFinal(data, 0, count)
    }

    fun open(key: SecretKey, purpose: String, data: ByteArray): ByteArray {
        require(data.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(purpose.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12)
    }
}

/** Independent authenticated chunks let Media3 seek without loading an entire episode. */
internal class ChunkReader(private val input: RandomAccessFile, private val key: SecretKey,
                           private val id: String, val size: Long) : Closeable {
    private var loaded = -1L
    private var buffer = byteArrayOf()
    init {
        require(size in 1..MAX && input.length() == diskSize(size))
    }

    fun read(at: Long, dst: ByteArray, offset: Int, length: Int): Int {
        require(at in 0..size)
        if (length == 0) return 0
        if (at == size) return -1
        val block = at / BLOCK
        if (block != loaded) {
            val encrypted = ByteArray(minOf(BLOCK.toLong(), size - block * BLOCK).toInt() + 28)
            input.seek(block * (BLOCK + 28))
            input.readFully(encrypted)
            buffer = PrivateStorage.open(key, "$id/$size/$block", encrypted)
            loaded = block
        }
        val start = (at % BLOCK).toInt()
        val n = minOf(length, buffer.size - start)
        buffer.copyInto(dst, offset, start, start + n)
        return n
    }
    override fun close() { input.close() }

    companion object {
        const val BLOCK = 256 * 1024
        const val MAX = 4L * 1024 * 1024 * 1024
        fun diskSize(n: Long) = n + ((n + BLOCK - 1) / BLOCK) * 28
        fun write(file: File, key: SecretKey, id: String, size: Long,
                  fill: (ByteArray, Int, Int) -> Int, progress: (Long) -> Unit) {
            require(size in 1..MAX)
            val buffer = ByteArray(BLOCK)
            FileOutputStream(file).use { out ->
                var written = 0L
                while (written < size) {
                    val count = minOf(BLOCK.toLong(), size - written).toInt()
                    var used = 0
                    while (used < count) {
                        val read = fill(buffer, used, count - used)
                        if (read <= 0) throw EOFException()
                        used += read
                    }
                    val block = written / BLOCK
                    out.write(PrivateStorage.seal(key, "$id/$size/$block", buffer, count))
                    written += count
                    progress(written)
                }
                out.fd.sync()
            }
        }
    }
}

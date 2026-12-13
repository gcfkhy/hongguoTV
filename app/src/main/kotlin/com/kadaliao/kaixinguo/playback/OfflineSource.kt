package com.kadaliao.kaixinguo.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.kadaliao.kaixinguo.model.*
import java.io.*

/** A local seek never falls back to the network, including after a damaged cache entry. */
class OfflineSource(private val dir: File, private val online: DataSource) : DataSource by online {
    private var reader: ChunkReader? = null
    private var position = 0L
    private var end = 0L
    private var location: Uri? = null
    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        if (uri.scheme != "duanju-offline") return online.open(dataSpec)
        try {
            require(uri.host == "media")
            val e = SavedEpisode.read(dir, requireNotNull(uri.lastPathSegment))
            if (e.expired) throw IOException("离线有效期已结束，请联网重新下载")
            position = dataSpec.position
            require(position in 0..e.bytes)
            end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) e.bytes
                else position + minOf(dataSpec.length, e.bytes - position)
            val key = PrivateStorage.key(PrivateStorage.MEDIA)
            val input = RandomAccessFile(File(dir, e.id + ".bin"), "r")
            try {
                reader = ChunkReader(input, key, e.id, e.bytes)
            } catch (error: Exception) {
                input.close()
                throw error
            }
            location = uri
            return end - position
        } catch (error: Exception) {
            throw IOException("无法打开离线视频，请重新下载", error)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val local = reader ?: return online.read(buffer, offset, length)
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        try {
            val n = local.read(position, buffer, offset, minOf(length.toLong(), end - position).toInt())
            if (n > 0) position += n
            return n
        } catch (error: Exception) {
            throw IOException("离线视频无法读取，请重新下载", error)
        }
    }

    override fun getUri() = location ?: online.uri
    override fun close() {
        val local = reader ?: return online.close()
        reader = null
        location = null
        local.close()
    }
}

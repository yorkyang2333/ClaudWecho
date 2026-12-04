package com.yorkyang2333.claudwecho.data

import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun songIdForStream(uri: Uri): Long? =
    if (uri.scheme == "netease") uri.lastPathSegment?.toLongOrNull() else null

internal class SongStreamUrls(private val repository: MainRepository) {
    data class Entry(val uri: Uri, val expiresAtMs: Long)

    private val entries = LruCache<Long, Entry>(32)

    fun get(id: Long): Entry? = entries.get(id)?.takeIf {
        SystemClock.elapsedRealtime() < it.expiresAtMs
    }

    fun resolve(id: Long): Uri {
        val url = runBlocking { repository.getSongUrl(id) }?.toHttpUrlOrNull()
        if (url == null) return "https://music.163.com/song/media/outer/url?id=$id.mp3".toUri()

        val uri = url.toString().toUri()
        entries.put(id, Entry(uri, SystemClock.elapsedRealtime() + 5 * 60_000L))
        return uri
    }

    fun invalidate(id: Long, uri: Uri) = synchronized(entries) {
        if (entries.get(id)?.uri == uri) entries.remove(id)
    }
}

@OptIn(UnstableApi::class)
internal class SongStreamDataSource(
    private val upstream: DataSource,
    private val urls: SongStreamUrls
) : DataSource by upstream {
    override fun open(dataSpec: DataSpec): Long {
        val id = songIdForStream(dataSpec.uri) ?: return upstream.open(dataSpec)
        val cached = urls.get(id)
        val uri = cached?.uri ?: urls.resolve(id)
        try {
            return upstream.open(dataSpec.withUri(uri))
        } catch (error: InvalidResponseCodeException) {
            if (error.responseCode !in expiredUrlResponseCodes) throw error
            urls.invalidate(id, uri)
            if (cached == null) throw error

            upstream.close()
            val freshUri = urls.get(id)?.uri ?: urls.resolve(id)
            try {
                return upstream.open(dataSpec.withUri(freshUri))
            } catch (retryError: InvalidResponseCodeException) {
                if (retryError.responseCode in expiredUrlResponseCodes) urls.invalidate(id, freshUri)
                throw retryError
            }
        }
    }

    private companion object {
        val expiredUrlResponseCodes = setOf(401, 403, 404, 410)
    }
}

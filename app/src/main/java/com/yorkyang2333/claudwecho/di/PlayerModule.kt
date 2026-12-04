package com.yorkyang2333.claudwecho.di

import android.content.Context
import android.util.Log
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.yorkyang2333.claudwecho.data.MainRepository
import com.yorkyang2333.claudwecho.data.SongStreamDataSource
import com.yorkyang2333.claudwecho.data.SongStreamUrls
import com.yorkyang2333.claudwecho.data.songIdForStream
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.io.File
import java.util.TreeSet

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DynamicLruCacheEvictor(
    private var maxBytes: Long
) : CacheEvictor {
    private val leastRecentlyUsed = TreeSet<CacheSpan> { a, b ->
        if (a.lastTouchTimestamp != b.lastTouchTimestamp) {
            if (a.lastTouchTimestamp < b.lastTouchTimestamp) -1 else 1
        } else {
            a.compareTo(b)
        }
    }
    private var currentSize: Long = 0

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() {}

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != -1L) {
            evictCache(cache, length)
        }
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.add(span)
        currentSize += span.length
        evictCache(cache, 0)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.remove(span)
        currentSize -= span.length
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    // Called while holding the same cache lock as the eviction callbacks.
    fun updateLimit(cache: SimpleCache, maxBytes: Long) {
        this.maxBytes = maxBytes
        evictCache(cache, 0)
    }

    private fun evictCache(cache: Cache, requiredBytes: Long) {
        while (currentSize + requiredBytes > maxBytes && leastRecentlyUsed.isNotEmpty()) {
            val sizeBeforeEviction = currentSize
            try {
                cache.removeSpan(leastRecentlyUsed.first())
            } catch (e: Cache.CacheException) {
                Log.w("AudioCache", "Unable to evict a cache span", e)
                break
            }
            if (currentSize == sizeBeforeEviction) break
        }
    }
}

val playerModule = createPlayerModule()

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun createPlayerModule() = module {
    single {
        val context: Context = androidContext()
        val prefs = context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE)
        val limitMb = prefs.getInt("audio_cache_limit_mb", 500)
        DynamicLruCacheEvictor(limitMb * 1024 * 1024L)
    }

    single {
        val context: Context = androidContext()
        val cacheDir = File(context.cacheDir, AUDIO_CACHE_DIRECTORY)
        val evictor: DynamicLruCacheEvictor = get()
        val databaseProvider = StandaloneDatabaseProvider(context)
        
        SimpleCache(cacheDir, evictor, databaseProvider)
    }

    single {
        val cache: SimpleCache = get()
        val repository: MainRepository = get()
        val urls = SongStreamUrls(repository)
        // The API client's BODY logger drains the audio response before playback can read it.
        val http = OkHttpDataSource.Factory(get<OkHttpClient>(named("baseHttpClient")))
        CacheDataSource.Factory()
            .setCache(cache)
            .setCacheKeyFactory { spec ->
                spec.key ?: songIdForStream(spec.uri)?.toString() ?: spec.uri.toString()
            }
            .setUpstreamDataSourceFactory { SongStreamDataSource(http.createDataSource(), urls) }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    single {
        val context: Context = androidContext()
        val cacheDataSourceFactory: CacheDataSource.Factory = get()
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(cacheDataSourceFactory))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(30_000, 50_000, 1_000, 2_000)
                    .build()
            )
            .build()
    }
}

internal const val AUDIO_CACHE_DIRECTORY = "media_cache"

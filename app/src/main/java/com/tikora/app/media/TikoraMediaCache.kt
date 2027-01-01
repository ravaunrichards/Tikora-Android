package com.tikora.app.media

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Bounded private app media cache for the native For You feed.
 * Media is stored under this app's private cache directory and evicted
 * least-recently-used when it reaches the configured size limit.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
object TikoraMediaCache {
    private const val MAX_CACHE_BYTES = 300L * 1024L * 1024L
    @Volatile private var instance: SimpleCache? = null

    fun dataSourceFactory(context: Context): CacheDataSource.Factory {
        val appContext = context.applicationContext
        val cache = instance ?: synchronized(this) {
            instance ?: SimpleCache(
                File(appContext.cacheDir, "tikora-video-cache"),
                LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                StandaloneDatabaseProvider(appContext)
            ).also { instance = it }
        }
        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
        val upstream = DefaultDataSource.Factory(appContext, http)
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}

package dev.mako.vita.code

import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.CacheStrategy.ReadResult
import coil3.network.CacheStrategy.WriteResult
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options

/**
 * Chat and Gallery share a disk key across signed links for the same file revision.
 * Coil normally caches 404 and 410 too. A failed link must not outlive its replacement,
 * including failures already on disk when the app is upgraded.
 */
@OptIn(ExperimentalCoilApi::class)
internal object PictureCacheStrategy : CacheStrategy {
    override suspend fun read(cacheResponse: NetworkResponse, networkRequest: NetworkRequest, options: Options): ReadResult =
        if (cacheResponse.code in 200..299) ReadResult(cacheResponse) else ReadResult(networkRequest)

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): WriteResult = when {
        networkResponse.code in 200..299 || (networkResponse.code == 304 && cacheResponse?.code in 200..299) ->
            CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
        else -> WriteResult.DISABLED
    }
}

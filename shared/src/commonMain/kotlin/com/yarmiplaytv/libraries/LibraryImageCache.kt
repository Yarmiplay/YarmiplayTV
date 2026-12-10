package com.yarmiplaytv.libraries

import coil3.annotation.ExperimentalCoilApi
import coil3.intercept.Interceptor
import coil3.network.CacheStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.Options

/**
 * Disk cache follows `Cache-Control` when the server sent one, so a picture whose `max-age` has
 * passed is fetched again and one that is still fresh is kept. A response with no cache header
 * stays on Coil's usual disk cache, which is what posters from other servers already do.
 */
@OptIn(ExperimentalCoilApi::class, kotlin.time.ExperimentalTime::class)
class LibraryImageCacheStrategy : CacheStrategy {
    private val controlled = CacheControlCacheStrategy()

    override suspend fun read(
        cacheResponse: NetworkResponse,
        networkRequest: NetworkRequest,
        options: Options,
    ): CacheStrategy.ReadResult {
        if (cacheResponse.headers["Cache-Control"] == null) {
            return CacheStrategy.DEFAULT.read(cacheResponse, networkRequest, options)
        }
        return controlled.read(cacheResponse, networkRequest, options)
    }

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult {
        if (networkResponse.headers["Cache-Control"] == null) {
            return CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
        }
        return controlled.write(cacheResponse, networkRequest, networkResponse, options)
    }
}

/**
 * A library card adds `#generation` once the server's cache lifetime has passed. The request and
 * the disk cache use the server's URL. The memory cache key keeps the generation, so the bitmap
 * from before the change is not used.
 */
class LibraryImageCacheInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val data = chain.request.data as? String ?: return chain.proceed()
        val canonical = ServerLibraryImageFreshness.canonicalUrl(data)
        if (canonical == data) return chain.proceed()
        val request = ImageRequest.Builder(chain.request)
            .data(canonical)
            .memoryCacheKey(data)
            .diskCacheKey(canonical)
            .build()
        return chain.withRequest(request).proceed()
    }
}

package com.fourvill.azurewaves

import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.fourvill.azurewaves.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Prefs.init(this)
        Store.init(this)
    }

    override fun newImageLoader(): ImageLoader = imageLoader

    companion object {
        lateinit var instance: App
            private set

        /** Background scope for small disk writes (DataStore). */
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** One shared OkHttp client for InnerTube JSON calls and cover downloads. */
        val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        /** Coil with a small memory cache (12 MB, no strong references) and RGB_565 bitmaps. */
        val imageLoader: ImageLoader by lazy {
            ImageLoader.Builder(instance)
                .okHttpClient { http }
                .memoryCache {
                    MemoryCache.Builder(instance)
                        .maxSizeBytes(12 * 1024 * 1024)
                        .strongReferencesEnabled(false)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(instance.cacheDir.resolve("covers"))
                        .maxSizeBytes(64L * 1024 * 1024)
                        .build()
                }
                .bitmapConfig(Bitmap.Config.RGB_565)
                .crossfade(false)
                .build()
        }
    }
}

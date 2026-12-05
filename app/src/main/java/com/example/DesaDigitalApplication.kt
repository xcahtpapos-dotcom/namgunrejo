package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.util.CloudinaryUploader
import com.example.util.DesaMediaFetcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class DesaDigitalApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        CloudinaryUploader.init(this)
    }

    override fun newImageLoader(): ImageLoader {
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .respectCacheHeaders(false)
            .components {
                add(DesaMediaFetcher.Factory(applicationContext))
            }
            .crossfade(true)
            .build()
    }
}

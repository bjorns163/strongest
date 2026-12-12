package com.strongest.app

import android.app.Application
import android.content.res.Resources
import android.os.Build.VERSION.SDK_INT
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import com.strongest.app.utils.AppLanguageManager
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class StrongestApp : Application(), SingletonImageLoader.Factory {

    // Strings formatted from the application context (workout names, the notification) follow the
    // language picked in Settings; Android 13+ does this by itself.
    override fun getResources(): Resources = AppLanguageManager.resources(this, super.getResources())

    val staticImageLoader: ImageLoader by lazy {
        ImageLoader.Builder(this).build()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                if (SDK_INT >= 28) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }
}

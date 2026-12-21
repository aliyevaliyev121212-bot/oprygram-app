package app.oprygram

import android.app.Application
import app.oprygram.net.ApiClient
import app.oprygram.session.Session
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.OkHttpClient

class OpryGramApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Session.init(this)
    }

    override fun newImageLoader(): ImageLoader {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val token = ApiClient.token
                val next = if (!token.isNullOrBlank() && url.startsWith("${ApiClient.baseUrl}/api/media/")) {
                    req.newBuilder()
                        .header("Authorization", "Bearer $token")
                        .build()
                } else {
                    req
                }
                chain.proceed(next)
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(okHttp)
            .build()
    }
}

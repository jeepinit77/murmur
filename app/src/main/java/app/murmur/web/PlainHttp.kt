package app.murmur.web

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * Plain (unencrypted) http is allowed in the network security config only because some sites
 * still serve pages that way. This keeps it to the requests that need it: reading a page and its
 * site icon. Every other request must use https, including each redirect.
 */
object PlainHttp {
    /** Tag a request with this to let it, and its redirects, use plain http. */
    object Allowed

    fun Request.Builder.allowPlainHttp(): Request.Builder = tag(Allowed::class.java, Allowed)

    /** A network interceptor, so it sees every redirect as well as the first request. */
    val httpsOnly = Interceptor { chain ->
        val request = chain.request()
        if (!request.url.isHttps && request.tag(Allowed::class.java) == null) {
            throw IOException("Plain http isn't allowed for ${request.url.host}")
        }
        chain.proceed(request)
    }
}

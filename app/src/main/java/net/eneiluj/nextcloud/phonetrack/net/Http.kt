package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.tls.OkHostnameVerifier
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The one HTTP client for every connection the app makes to a server (the Nextcloud sign-in
 * library has its own). Built in:
 * - the certificate check ([PinningTrustManager]): system trust, then the user's pinned certificates;
 * - HTTPS only, unless the user allowed plain HTTP for that address ([AllowedHttpAddresses]);
 * - redirects followed only to the same host, never from https:// to http://, at most 5.
 */
object Http {

    private const val MAX_REDIRECTS = 5

    @Volatile
    private var shared: OkHttpClient? = null

    @JvmStatic
    fun client(context: Context): OkHttpClient =
        shared ?: synchronized(this) {
            shared ?: build(
                PinningTrustManager.get(context),
                AllowedHttpAddresses.get(context),
                "phonetrack-android/" + SupportUtil.getAppVersionName(context),
            ).also { shared = it }
        }

    /**
     * For Test connection in a job editor: also allows plain HTTP to [url]'s address, whose
     * checkbox may be ticked but not saved yet.
     */
    @JvmStatic
    fun clientAllowingHttpTo(context: Context, url: String): OkHttpClient {
        val shared = client(context)
        val extra = url.toHttpUrlOrNull() ?: return shared
        return shared.newBuilder().apply {
            interceptors().removeAll { it is CleartextCheck }
            interceptors().add(1, CleartextCheck(AllowedHttpAddresses.get(context), extra))
        }.build()
    }

    /**
     * @param allowedHttp null: no plain HTTP at all.
     */
    fun build(trust: PinningTrustManager, allowedHttp: AllowedHttpAddresses?, userAgent: String): OkHttpClient =
        OkHttpClient.Builder()
            .sslSocketFactory(trust.socketFactory(), trust)
            .hostnameVerifier(trust.hostnameVerifier(OkHostnameVerifier))
            .followRedirects(false) // RedirectCheck follows the safe ones
            .followSslRedirects(false)
            // application interceptors run in this order, so every redirect is checked for HTTP too
            .addInterceptor(RedirectCheck())
            .addInterceptor(CleartextCheck(allowedHttp))
            .addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(
                    if (request.header("User-Agent") != null) request
                    else request.newBuilder().header("User-Agent", userAgent).build()
                )
            }
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

    private class CleartextCheck(
        private val allowed: AllowedHttpAddresses?,
        private val alsoAllowed: HttpUrl? = null,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val url = chain.request().url
            val extra = alsoAllowed != null && !alsoAllowed.isHttps &&
                alsoAllowed.host.equals(url.host, ignoreCase = true) && alsoAllowed.port == url.port
            if (!url.isHttps && !extra) {
                if (allowed == null) throw CleartextNotAllowedException(url.host)
                allowed.check(url.toUrl())
            }
            return chain.proceed(chain.request())
        }
    }

    private class RedirectCheck : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            var request: Request = chain.request()
            var redirects = 0
            while (true) {
                val response = chain.proceed(request)
                if (!response.isRedirect) return response
                val code = response.code
                val target = response.header("Location")?.let { request.url.resolve(it) }
                response.close()
                when {
                    target == null || redirects == MAX_REDIRECTS ||
                        !target.host.equals(request.url.host, ignoreCase = true) ||
                        // credentials and positions would go out in clear
                        (request.url.isHttps && !target.isHttps) ->
                        throw ServerException("Illegal redirect: $code", code)
                }
                redirects++
                // the same request (method, body, login) to the new address on the same host
                request = request.newBuilder().url(target!!).build()
            }
        }
    }
}

/**
 * The server answered, but not with what was expected: an error status, a refused redirect, or a
 * reply that can't be read. [code] is the HTTP status, or 0. Messages match the app's English-only
 * connection errors.
 */
open class ServerException(message: String, val code: Int = 0) : IOException(message) {
    companion object {
        /** Error statuses, as the old connection code reported them. */
        @JvmStatic
        fun forStatus(code: Int): ServerException =
            if (code == 401) ServerException("Authorization failure: $code", code)
            else ServerException("HTTP error code: $code", code)

        @JvmStatic
        fun badReply(cause: Throwable? = null): ServerException =
            ServerException("Server response error").also { if (cause != null) it.initCause(cause) }
    }
}

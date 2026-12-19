package com.kc.board.online

import android.content.Context
import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Accepts exactly the certificates whose public key is pinned; the CA system plays no part. */
internal class PinnedTrustManager(private val pins: Set<String>) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("client certificates are not used")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("empty chain")
        leaf.checkValidity()
        if (spkiPin(leaf) !in pins) throw CertificateException("server key does not match the pinned fingerprint")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun spkiPin(cert: X509Certificate): String =
            android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded), android.util.Base64.NO_WRAP)
    }
}

/** One shared OkHttp client for the API and the game WebSocket, rebuilt when the server setting changes. */
internal object OnlineHttp {
    @Volatile private var cached: Pair<String, OkHttpClient>? = null

    fun client(context: Context): OkHttpClient {
        val dev = ServerConfig.devServer(context)
        val server = if (dev == null) ServerConfig.server(context) else null
        val key = dev ?: server?.toString().orEmpty()
        cached?.let { (k, client) -> if (k == key) return client }
        return build(server).also { cached = key to it }
    }

    /** A client for [server] (null: plain defaults, as for the debug server). Also used to test a server before saving it. */
    fun build(server: ServerAddress?): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            // The server pings every 20 s; this detects a dead connection from our side too.
            .pingInterval(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        val pin = server?.pin
        if (pin != null) {
            val trust = PinnedTrustManager(setOf(pin))
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
            builder.sslSocketFactory(tls.socketFactory, trust)
            // The pinned key is the identity; the name must still be the one set so a redirect cannot go elsewhere.
            builder.hostnameVerifier(HostnameVerifier { host, _ -> host.equals(server.host, ignoreCase = true) })
        }
        // Without a pin, OkHttp's defaults apply: the system CA store and the usual host name check.
        return builder.build()
    }
}

package dev.nebulauncher.net

import dev.nebulauncher.widgets.lang.Pins
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

fun openHttp(
    url: String,
    connectTimeout: Int = 15_000,
    readTimeout: Int = 30_000,
): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).also {
        it.connectTimeout = connectTimeout
        it.readTimeout = readTimeout
    }

fun HttpsURLConnection.pin(pin: String) {
    sslSocketFactory = pinnedSocketFactory(pin)
    hostnameVerifier = HostnameVerifier { _, _ -> true }
}

/** Android reuses a pinned connection only with the same factory. */
private val pinnedFactories = ConcurrentHashMap<String, SSLSocketFactory>()

fun pinnedSocketFactory(pin: String): SSLSocketFactory = pinnedFactories.getOrPut(pin) { pinnedFactory(pin) }

private fun pinnedFactory(pin: String): SSLSocketFactory {
    val trust =
        object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>,
                authType: String,
            ) = throw CertificateException("no client certificates")

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>,
                authType: String,
            ) {
                val had = Pins.of((chain.firstOrNull() ?: throw CertificateException("no certificate")).encoded)
                if (had != pin) throw CertificateException("the server's certificate isn't the pinned one; its SHA-256 is $had")
            }

            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }.socketFactory
}

fun httpGet(
    url: String,
    connectTimeout: Int = 10_000,
    readTimeout: Int = 20_000,
): ByteArray {
    val c = openHttp(url, connectTimeout, readTimeout)
    c.useCaches = false
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for $url")
        return c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}

package com.pulsarnav.app.wifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared HTTP helper that routes requests over Cellular mobile data even when the phone is
 * connected to the bike's internetless SoftAP Wi-Fi network (192.168.x.x).
 */
object CellularNetworkHttp {

    const val USER_AGENT = "NS4Z-Android/1.4.8 (https://github.com/Az-har/ns4z)"

    @Volatile
    private var cachedCellularNetwork: Network? = null

    private val pinLock = Any()
    private var persistentCellCallback: ConnectivityManager.NetworkCallback? = null
    private var persistentCellCm: ConnectivityManager? = null
    private var pendingCellLatch: CountDownLatch? = null

    fun getText(
        context: Context,
        url: String,
        connectTimeoutMs: Int = 4500,
        readTimeoutMs: Int = 5500,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = 2 * 1024 * 1024
    ): String? {
        return withHttpConnection(context, url, "GET", connectTimeoutMs, readTimeoutMs, headers) { conn ->
            if (conn.responseCode !in 200..299) {
                try { conn.errorStream?.close() } catch (_: Exception) {}
                return@withHttpConnection null
            }
            val bytes = readBounded(conn.inputStream, maxBytes, allowTruncate = false) ?: return@withHttpConnection null
            String(bytes, StandardCharsets.UTF_8)
        }
    }

    fun getBytes(
        context: Context,
        url: String,
        connectTimeoutMs: Int = 3500,
        readTimeoutMs: Int = 4500,
        maxBytes: Int = 1024 * 1024,
        headers: Map<String, String> = emptyMap()
    ): ByteArray? {
        return withHttpConnection(context, url, "GET", connectTimeoutMs, readTimeoutMs, headers) { conn ->
            if (conn.responseCode !in 200..299) {
                try { conn.errorStream?.close() } catch (_: Exception) {}
                return@withHttpConnection null
            }
            readBounded(conn.inputStream, maxBytes, allowTruncate = false)
        }
    }

    fun postFormText(
        context: Context,
        url: String,
        encodedBody: String,
        connectTimeoutMs: Int = 3500,
        readTimeoutMs: Int = 4500
    ): String? {
        return withHttpConnection(
            context = context,
            urlString = url,
            method = "POST",
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
            headers = mapOf("Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8"),
            prepare = { conn ->
                conn.doOutput = true
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(encodedBody) }
            }
        ) { conn ->
            if (conn.responseCode !in 200..299) {
                try { conn.errorStream?.close() } catch (_: Exception) {}
                return@withHttpConnection null
            }
            val bytes = readBounded(conn.inputStream, 512 * 1024, allowTruncate = false) ?: return@withHttpConnection null
            String(bytes, StandardCharsets.UTF_8)
        }
    }

    /**
     * Resolves shortened URLs (e.g., `maps.app.goo.gl/...`) while keeping every redirect hop
     * bound to the active cellular [Network] when available. Also extracts canonical / `og:url`
     * links from HTML meta tags if the redirect lands on a Firebase Dynamic Link or Maps preview page.
     */
    fun resolveFinalUrl(context: Context, initialUrl: String, maxHops: Int = 6): String {
        var current = initialUrl
        val appCtx = context.applicationContext
        return withPreferredNetwork(appCtx) { network ->
            if (network == null && !hasUsableDefaultInternet(
                    appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                )
            ) {
                return@withPreferredNetwork current
            }
            for (hop in 0 until maxHops) {
                var conn: HttpURLConnection? = null
                try {
                    val u = URL(current)
                    conn = (network?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "GET"
                    conn.connectTimeout = 4000
                    conn.readTimeout = 4500
                    conn.setRequestProperty("User-Agent", USER_AGENT)
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location")?.trim()
                        try { conn.inputStream?.close() } catch (_: Exception) {}
                        try { conn.errorStream?.close() } catch (_: Exception) {}
                        if (location == null) break
                        val (nextTarget, continueHttp) = resolveRedirectTarget(current, location)
                        current = nextTarget
                        if (!continueHttp) break
                        continue
                    }
                    if (code in 200..299) {
                        val ct = conn.contentType.orEmpty()
                        if (ct.contains("text/html", ignoreCase = true)) {
                            val headBytes = readBounded(conn.inputStream, 32 * 1024, allowTruncate = true)
                            if (headBytes != null) {
                                val html = String(headBytes, StandardCharsets.UTF_8)
                                val metaUrl = extractMetaUrlFromHtml(html)
                                if (!metaUrl.isNullOrBlank() && metaUrl != current) {
                                    current = metaUrl
                                }
                            }
                        } else {
                            try { conn.inputStream?.close() } catch (_: Exception) {}
                        }
                    } else {
                        try { conn.errorStream?.close() } catch (_: Exception) {}
                    }
                    break
                } catch (_: Exception) {
                    val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    if (network != null && cm != null) {
                        synchronized(pinLock) {
                            if (cachedCellularNetwork == network && cm.getNetworkCapabilities(network) == null) {
                                cachedCellularNetwork = null
                            }
                        }
                    }
                    break
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }
            current
        }
    }

    private val REGEX_OG_URL = Regex("""<meta[^>]+property=["']og:url["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val REGEX_CANONICAL_URL = Regex("""<link[^>]+rel=["']canonical["'][^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val REGEX_FALLBACK_URL = Regex("""(?:^|;)S\.browser_fallback_url=([^;]+)""")
    private val REGEX_INTENT_SCHEME = Regex("""(?:^|;)scheme=([a-zA-Z0-9+.-]+)""")

    internal fun extractMetaUrlFromHtml(html: String): String? {
        REGEX_OG_URL.find(html)?.groupValues?.getOrNull(1)?.let { return it }
        REGEX_CANONICAL_URL.find(html)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    internal fun extractIntentFallbackOrGeoUri(intentUri: String): String? {
        if (!intentUri.startsWith("intent://", ignoreCase = true)) return null
        val fragmentIndex = intentUri.indexOf("#Intent", ignoreCase = true)
        val authorityAndPath = if (fragmentIndex >= 0) {
            intentUri.substring("intent://".length, fragmentIndex)
        } else {
            intentUri.removePrefix("intent://")
        }
        val intentMeta = if (fragmentIndex >= 0) intentUri.substring(fragmentIndex + "#Intent".length) else ""

        val fallbackMatch = REGEX_FALLBACK_URL.find(intentMeta)
        val rawFallback = fallbackMatch?.groupValues?.getOrNull(1)
        if (!rawFallback.isNullOrBlank()) {
            val decoded = try {
                URLDecoder.decode(rawFallback, StandardCharsets.UTF_8.name())
            } catch (_: Exception) {
                rawFallback
            }.trim()
            if (decoded.isNotEmpty()) return decoded
        }

        val schemeMatch = REGEX_INTENT_SCHEME.find(intentMeta)
        val scheme = schemeMatch?.groupValues?.getOrNull(1)?.lowercase()
        if (!scheme.isNullOrBlank() && authorityAndPath.isNotBlank()) {
            return "$scheme://$authorityAndPath"
        }
        if (authorityAndPath.isNotBlank() && authorityAndPath.contains('.')) {
            return "https://$authorityAndPath"
        }
        return null
    }

    internal fun resolveRedirectTarget(baseUrl: String, location: String): Pair<String, Boolean> {
        val trimmed = location.trim()
        if (trimmed.startsWith("geo:", ignoreCase = true) ||
            trimmed.startsWith("google.navigation:", ignoreCase = true)
        ) {
            return trimmed to false
        }
        if (trimmed.startsWith("intent://", ignoreCase = true)) {
            val extracted = extractIntentFallbackOrGeoUri(trimmed)
            if (!extracted.isNullOrBlank()) {
                val isHttp = extracted.startsWith("http://", ignoreCase = true) ||
                    extracted.startsWith("https://", ignoreCase = true)
                return extracted to isHttp
            }
            return trimmed to false
        }
        val resolved = URL(URL(baseUrl), trimmed).toString()
        val isHttp = resolved.startsWith("http://", ignoreCase = true) ||
            resolved.startsWith("https://", ignoreCase = true)
        return resolved to isHttp
    }

    private fun <T> withHttpConnection(
        context: Context,
        urlString: String,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String>,
        prepare: ((HttpURLConnection) -> Unit)? = null,
        block: (HttpURLConnection) -> T?
    ): T? {
        val appCtx = context.applicationContext
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        return withPreferredNetwork(appCtx) { network ->
            if (network == null && !hasUsableDefaultInternet(cm)) {
                return@withPreferredNetwork null
            }
            var conn: HttpURLConnection? = null
            try {
                if (!urlString.startsWith("http://", ignoreCase = true) &&
                    !urlString.startsWith("https://", ignoreCase = true)
                ) {
                    return@withPreferredNetwork null
                }
                val url = URL(urlString)
                conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
                conn.requestMethod = method
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.setRequestProperty("User-Agent", USER_AGENT)
                for ((k, v) in headers) {
                    conn.setRequestProperty(k, v)
                }
                prepare?.invoke(conn)
                block(conn)
            } catch (_: Exception) {
                if (network != null && cm != null) {
                    synchronized(pinLock) {
                        if (cachedCellularNetwork == network && cm.getNetworkCapabilities(network) == null) {
                            cachedCellularNetwork = null
                        }
                    }
                }
                null
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun releaseCellularPin() {
        synchronized(pinLock) {
            val cb = persistentCellCallback
            val cm = persistentCellCm
            persistentCellCallback = null
            persistentCellCm = null
            pendingCellLatch?.countDown()
            pendingCellLatch = null
            cachedCellularNetwork = null
            if (cb != null && cm != null) {
                try {
                    cm.unregisterNetworkCallback(cb)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun <T> withPreferredNetwork(context: Context, block: (Network?) -> T): T {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return block(null)

        // Fast path: if default network already has validated internet (normal home Wi-Fi or cellular),
        // use it directly unless we are currently on an unvalidated/internetless Wi-Fi SoftAP.
        if (hasUsableDefaultInternet(cm) && !isDefaultInternetlessWifi(cm)) {
            releaseCellularPin()
            return block(null)
        }
        val existingCell = findExistingCellularInternet(cm)
        if (existingCell != null) {
            synchronized(pinLock) { cachedCellularNetwork = existingCell }
            return block(existingCell)
        }

        // Slow path: SoftAP is active while cellular hasn't been pinned yet; share one persistent request + latch
        // across all concurrent tile/route callers so we never churn temporary OS network callbacks.
        val existingCell2 = findExistingCellularInternet(cm)
        if (existingCell2 != null) {
            synchronized(pinLock) { cachedCellularNetwork = existingCell2 }
            return block(existingCell2)
        }
        val requestedNet = AtomicReference<Network?>(null)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CHANGE_NETWORK_STATE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                val waitLatch: CountDownLatch
                synchronized(pinLock) {
                    val activeLatch = pendingCellLatch
                    if (persistentCellCallback != null && activeLatch != null) {
                        waitLatch = activeLatch
                    } else {
                        val prevCb = persistentCellCallback
                        val prevCm = persistentCellCm
                        persistentCellCallback = null
                        persistentCellCm = null
                        if (prevCb != null && prevCm != null) {
                            try { prevCm.unregisterNetworkCallback(prevCb) } catch (_: Exception) {}
                        }
                        val newLatch = CountDownLatch(1)
                        val req = NetworkRequest.Builder()
                            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                            .build()
                        val cb = object : ConnectivityManager.NetworkCallback() {
                            override fun onAvailable(network: Network) {
                                requestedNet.compareAndSet(null, network)
                                synchronized(pinLock) {
                                    cachedCellularNetwork = network
                                    if (pendingCellLatch === newLatch) {
                                        pendingCellLatch = null
                                    }
                                }
                                newLatch.countDown()
                            }

                            override fun onLost(network: Network) {
                                synchronized(pinLock) {
                                    if (cachedCellularNetwork == network) {
                                        cachedCellularNetwork = null
                                    }
                                    if (persistentCellCallback === this) {
                                        persistentCellCallback = null
                                        persistentCellCm = null
                                    }
                                    if (pendingCellLatch === newLatch) {
                                        pendingCellLatch = null
                                    }
                                }
                                newLatch.countDown()
                            }

                            override fun onUnavailable() {
                                synchronized(pinLock) {
                                    if (persistentCellCallback === this) {
                                        persistentCellCallback = null
                                        persistentCellCm = null
                                    }
                                    if (pendingCellLatch === newLatch) {
                                        pendingCellLatch = null
                                    }
                                }
                                newLatch.countDown()
                            }
                        }
                        cm.requestNetwork(req, cb, 2500)
                        persistentCellCallback = cb
                        persistentCellCm = cm
                        pendingCellLatch = newLatch
                        waitLatch = newLatch
                    }
                }
                waitLatch.await(2200L, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
            }
        }
        return block(requestedNet.get() ?: synchronized(pinLock) { cachedCellularNetwork } ?: findExistingCellularInternet(cm))
    }

    @Suppress("DEPRECATION")
    private fun findExistingCellularInternet(cm: ConnectivityManager): Network? {
        val cached = synchronized(pinLock) { cachedCellularNetwork }
        if (cached != null) {
            val caps = cm.getNetworkCapabilities(cached)
            if (caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return cached
            }
            if (caps == null) {
                synchronized(pinLock) {
                    if (cachedCellularNetwork == cached) cachedCellularNetwork = null
                }
            }
        }
        val all = try {
            cm.allNetworks
        } catch (_: Exception) {
            emptyArray()
        }
        var fallbackCandidate: Network? = null
        for (net in all) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
            ) {
                continue
            }
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return net
            }
            if (fallbackCandidate == null) {
                fallbackCandidate = net
            }
        }
        return fallbackCandidate
    }

    private fun isDefaultInternetlessWifi(cm: ConnectivityManager): Boolean {
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun hasUsableDefaultInternet(cm: ConnectivityManager?): Boolean {
        if (cm == null) return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun readBounded(stream: InputStream, maxBytes: Int, allowTruncate: Boolean): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                val allow = minOf(n, maxBytes - total)
                if (allow > 0) {
                    out.write(buf, 0, allow)
                    total += allow
                }
                if (total >= maxBytes) {
                    if (!allowTruncate && (n > allow || input.read() != -1)) {
                        return null
                    }
                    break
                }
            }
        }
        return out.toByteArray()
    }
}

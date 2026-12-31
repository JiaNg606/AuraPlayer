package btm.m.auraplayer.lxpro

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal data class JsCallResult(val ok: Boolean, val payload: String)

/**
 * 在应用进程内用无界面 WebView 运行 LX Music 音源脚本（ES2020/Proxy/TextDecoder 等现代特性）与曲库适配器。
 * 脚本的 lx.request 通过 `@JavascriptInterface` 同步回调原生 OkHttp 发请求，从而绕开 WebView CORS 与 POST body 限制。
 * 所有脚本共享一个 WebView，但每个脚本在各自独立的闭包运行时中求值（lx/globalThis 由 Proxy 影子化），互不污染。
 */
internal class LxWebRuntime(private val app: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsCallResult>>()
    private val seq = AtomicInteger(0)
    private var webView: WebView? = null
    @Volatile private var ready = CompletableDeferred<Unit>()
    @Volatile private var loadError: String? = null
    private val http = LxNativeHttp(app)

    private inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            loadError = null
            ready.complete(Unit)
        }

        @JavascriptInterface
        fun onResult(callId: Int, ok: Boolean, payload: String) {
            pending.remove(callId)?.complete(JsCallResult(ok, payload))
        }

        @JavascriptInterface
        fun request(requestJson: String): String = http.handle(requestJson)

        @JavascriptInterface
        fun log(message: String) {
            Log.d("LxProJs", message.take(1000))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebViewOnMain() {
        if (webView != null) return
        ready = CompletableDeferred()
        loadError = null
        val wv = WebView(app)
        wv.setBackgroundColor(Color.TRANSPARENT)
        wv.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = true
            allowContentAccess = false
            domStorageEnabled = false
            databaseEnabled = false
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = false
            blockNetworkLoads = true
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        wv.addJavascriptInterface(Bridge(), "AndroidLx")
        wv.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    loadError = error?.description?.toString() ?: "WebView load error"
                    ready.complete(Unit)
                }
            }
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                Log.w("LxWebRuntime", "WebView renderer gone, will recreate")
                resetState(view)
                return true
            }
        }
        webView = wv
        wv.loadUrl("file:///android_asset/lxpro/index.html")
    }

    private fun resetState(deadView: WebView?) {
        try { deadView?.destroy() } catch (_: Throwable) {}
        if (webView === deadView) webView = null
        for ((_, d) in pending) d.complete(JsCallResult(false, "WebView renderer gone"))
        pending.clear()
        ready.complete(Unit)
    }

    private suspend fun ensureReady() {
        withContext(Dispatchers.Main) { createWebViewOnMain() }
        try {
            withTimeout(10_000) { ready.await() }
        } catch (e: Exception) {
            throw IllegalStateException("LX 引擎初始化超时，请重启应用后重试")
        }
        loadError?.let { throw IllegalStateException("LX 引擎加载失败：$it") }
    }

    suspend fun evalAsync(method: String, args: List<String>, timeoutMs: Long = 20_000): JsCallResult {
        ensureReady()
        val callId = seq.incrementAndGet()
        val deferred = CompletableDeferred<JsCallResult>()
        pending[callId] = deferred
        val js = "window.LxPro && typeof window.LxPro.$method === 'function' ? window.LxPro.$method($callId${if (args.isEmpty()) "" else "," + args.joinToString(",")}) : (AndroidLx.onResult($callId,false,'method $method unavailable'), true)"
        withContext(Dispatchers.Main) {
            val wv = webView ?: throw IllegalStateException("LX 引擎未启动")
            wv.evaluateJavascript(js, null)
        }
        return try {
            withTimeout(timeoutMs + 2_000) { deferred.await() }
        } catch (e: Exception) {
            pending.remove(callId)
            JsCallResult(false, "LX 引擎调用超时")
        }
    }

    suspend fun loadScript(id: String, code: String, name: String, version: String, author: String, timeoutMs: Long = 12_000): JSONObject {
        val b64 = Base64.encodeToString(code.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val info = JSONObject().apply {
            put("name", name); put("version", version); put("author", author)
        }.toString()
        val res = evalAsync("load", listOf(JSONObject.quote(id), JSONObject.quote(b64), JSONObject.quote(info), timeoutMs.toString()), timeoutMs)
        if (!res.ok) throw IllegalStateException(res.payload.ifBlank { "脚本加载失败" })
        return runCatching { JSONObject(res.payload) }.getOrElse { JSONObject() }
    }

    suspend fun callScript(id: String, payload: JSONObject, timeoutMs: Long = 12_000): JsCallResult {
        val res = evalAsync("call", listOf(JSONObject.quote(id), JSONObject.quote(payload.toString()), timeoutMs.toString()), timeoutMs + 1_500)
        return res
    }

    fun unloadScript(id: String) {
        mainHandler.post {
            webView?.evaluateJavascript("window.LxPro && window.LxPro.unload(${JSONObject.quote(id)})", null)
        }
    }

    suspend fun catalog(op: String, args: JSONObject, timeoutMs: Long = 20_000): String {
        val res = evalAsync("catalogOp", listOf(JSONObject.quote(op), JSONObject.quote(args.toString())), timeoutMs)
        if (!res.ok) throw IllegalStateException(res.payload.ifBlank { "曲库请求失败" })
        return res.payload
    }

    suspend fun ping(): Boolean {
        val res = evalAsync("ping", emptyList(), 8_000)
        return res.ok
    }
}

/** 原生 HTTP 出口：供 lx.request 与曲库适配器使用；限制协议与私有地址，上限 8MiB。 */
internal class LxNativeHttp(private val app: Context) {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val maxAnswerBytes = 8 * 1024 * 1024
    private val maxRequestBytes = 2 * 1024 * 1024
    private val maxRedirects = 5
    private val userAgent = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    fun handle(requestJson: String): String {
        return try {
            val o = JSONObject(requestJson)
            val url = o.optString("url")
            if (url.isBlank() || url.length > 8192) throw IllegalArgumentException("invalid url")
            val method = (o.optString("method", "GET").ifBlank { "GET" }).uppercase()
            val timeoutMs = o.optLong("timeoutMs", 15_000L).coerceIn(1_000L, 45_000L)
            val bodyB64 = o.optString("body").takeIf { it.isNotBlank() && it != "null" }
            val bodyBytes = bodyB64?.let {
                val b = Base64.decode(it, Base64.DEFAULT)
                if (b.size > maxRequestBytes) throw IllegalArgumentException("request body too large")
                b
            }
            val headers = o.optJSONObject("headers") ?: JSONObject()
            var current = url
            var redirects = 0
            var response: okhttp3.Response? = null
            try {
                while (true) {
                    val httpUrl = validateUrl(current)
                    val builder = Request.Builder().url(httpUrl)
                    var hasUa = false
                    val names = headers.keys()
                    while (names.hasNext()) {
                        val name = names.next()
                        val value = headers.opt(name)?.toString() ?: continue
                        if (name.equals("host", true) || name.equals("content-length", true) || name.equals("connection", true)) continue
                        if (name.equals("user-agent", true) && value.isNotBlank()) hasUa = true
                        runCatching { builder.header(name, value) }
                    }
                    if (!hasUa) builder.header("User-Agent", userAgent)
                    val noBody = method == "GET" || method == "HEAD"
                    val mediaType = headers.optString("content-type").takeIf { it.isNotBlank() }?.toMediaTypeOrNull()
                    val requestBody = if (noBody) null else (bodyBytes ?: ByteArray(0)).toRequestBody(mediaType)
                    builder.method(method, requestBody)
                    val call = client.newCall(builder.build())
                    call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
                    val resp = try { call.execute() } catch (e: java.net.SocketTimeoutException) { throw IllegalStateException("timeout") }
                    if (resp.isRedirect) {
                        val location = resp.header("Location")
                        resp.close()
                        if (location.isNullOrBlank()) throw IllegalStateException("redirect without location")
                        redirects++
                        if (redirects > maxRedirects) throw IllegalStateException("too many redirects")
                        current = java.net.URI(current).resolve(location).toString()
                        continue
                    }
                    response = resp
                    break
                }
            } finally {
                // response closed below after read
            }
            val resp = response!!
            resp.use { r ->
                val hdr = JSONObject()
                for ((name, value) in r.headers) {
                    val key = name.lowercase()
                    if (!hdr.has(key)) hdr.put(key, value)
                }
                val source = r.body?.source()
                val bytes = if (source != null) {
                    val out = okio.Buffer()
                    var total = 0L
                    val scratch = ByteArray(16 * 1024)
                    while (true) {
                        val read = source.read(scratch, 0, scratch.size)
                        if (read <= 0) break
                        total += read
                        if (total > maxAnswerBytes) throw IllegalStateException("response too large")
                        out.write(scratch, 0, read)
                    }
                    out.readByteArray()
                } else ByteArray(0)
                val result = JSONObject()
                result.put("ok", true)
                result.put("statusCode", r.code)
                result.put("statusMessage", r.message)
                result.put("headers", hdr)
                result.put("body", Base64.encodeToString(bytes, Base64.NO_WRAP))
                result.toString()
            }
        } catch (e: Throwable) {
            JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName).toString()
        }
    }

    private fun validateUrl(url: String): okhttp3.HttpUrl {
        val parsed = url.toHttpUrlOrNull() ?: throw IllegalArgumentException("invalid url")
        if (parsed.scheme != "http" && parsed.scheme != "https") throw IllegalArgumentException("protocol not allowed")
        val host = parsed.host
        if (isPrivateHostLiteral(host)) throw IllegalArgumentException("private address blocked")
        val addresses = try { InetAddress.getAllByName(host) } catch (e: Exception) { emptyArray() }
        if (addresses.isEmpty()) throw IllegalArgumentException("could not resolve host")
        if (addresses.any { isPrivateAddress(it) }) throw IllegalArgumentException("private address blocked")
        return parsed
    }

    private fun isPrivateHostLiteral(host: String): Boolean {
        val h = host.lowercase().removeSurrounding("[", "]")
        return h == "localhost" || h.endsWith(".localhost") || h == "::1" || h == "0.0.0.0"
    }

    private fun isPrivateAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) return true
        if (addr is Inet4Address) {
            val b = addr.address
            val first = b[0].toInt() and 0xff
            val second = b[1].toInt() and 0xff
            if (first == 10) return true
            if (first == 127) return true
            if (first == 169 && second == 254) return true
            if (first == 172 && second in 16..31) return true
            if (first == 192 && second == 168) return true
            if (first == 100 && second in 64..127) return true
        }
        if (addr is Inet6Address) {
            val b = addr.address
            val first = b[0].toInt() and 0xff
            if ((first and 0xfe) == 0xfc) return true
            if (first == 0xfe && (b[1].toInt() and 0xc0) == 0x80) return true
        }
        return false
    }
}

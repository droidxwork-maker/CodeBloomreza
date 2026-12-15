package com.example.research

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.db.GovernanceDao
import com.example.data.db.ResearchCacheEntity
import com.example.security.SecurityGuards
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray as KxJsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume

enum class ResearchStatus {
    SUCCESS,
    PARTIAL_RESULTS,
    PAGE_BLOCKED,
    CAPTCHA_REQUIRED,
    LOGIN_REQUIRED,
    NETWORK_ERROR,
    SSL_ERROR,
    DOM_CHANGED,
    EXTRACTION_FAILED,
    TIMEOUT,
    CANCELLED,
    UNSUPPORTED_PAGE
}

data class SearchResultItem(
    val resultId: String,
    val engineId: String,
    val title: String,
    val destinationUrl: String,
    val displayedUrl: String,
    val snippet: String,
    val sourceDomain: String,
    val rank: Int,
    val retrievedAt: Long,
    val extractionConfidence: String
)

data class ExtractedWebPage(
    val originalUrl: String,
    val finalUrl: String,
    val title: String,
    val domain: String,
    val mainText: String,
    val headings: List<String>,
    val tablesJson: String,
    val status: ResearchStatus,
    val retrievedAt: Long,
    val contentHash: String,
    val linksJson: String = "[]",
    val actionLogs: List<String> = emptyList(),
    val renderedViaJs: Boolean = false
)

data class WebAutomationAction(
    val type: String, // wait, wait_for_selector, scroll, click, type, extract
    val selector: String = "",
    val text: String = "",
    val textContains: String = "",
    val direction: String = "down", // down, up, top, bottom
    val pixels: Int = 700,
    val ms: Long = 1_000L,
    val timeoutMs: Long = 5_000L,
    val submit: Boolean = false
)

data class WebViewSessionState(
    val isActive: Boolean = false,
    val currentUrl: String = "",
    val pageTitle: String = "",
    val progress: Int = 0,
    val lastStatus: ResearchStatus? = null,
    val engineId: String = "duckduckgo",
    val lastMessage: String = ""
)

interface SearchEngineAdapter {
    val engineId: String
    val displayName: String
    val adapterVersion: String
    fun buildSearchUrl(query: String, languageCode: String): String
    val domExtractionScript: String
}

object DuckDuckGoAdapter : SearchEngineAdapter {
    override val engineId = "duckduckgo"
    override val displayName = "DuckDuckGo (Web)"
    override val adapterVersion = "1.0"

    override fun buildSearchUrl(query: String, languageCode: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return "https://html.duckduckgo.com/html/?q=$encoded"
    }

    override val domExtractionScript: String = """
        (function() {
          try {
            var txt = (document.body ? document.body.innerText : '').toLowerCase();
            if (txt.indexOf('captcha') !== -1 || txt.indexOf('unusual traffic') !== -1) {
              return JSON.stringify({status: 'CAPTCHA_REQUIRED', results: []});
            }
            var items = [];
            var nodes = document.querySelectorAll('.result, .web-result, article');
            for (var i = 0; i < nodes.length && items.length < 10; i++) {
              var n = nodes[i];
              if (n.className && n.className.indexOf('result--ad') !== -1) continue;
              var a = n.querySelector('a.result__a, h2 a, a[href^="http"]');
              if (!a) continue;
              var href = a.href || '';
              if (!href || href.indexOf('duckduckgo.com/y.js') !== -1) continue;
              var title = (a.innerText || '').trim();
              var snipNode = n.querySelector('.result__snippet, p');
              var snippet = snipNode ? (snipNode.innerText || '').trim() : '';
              if (title.length > 0 && href.indexOf('http') === 0) {
                items.push({title: title, url: href, snippet: snippet});
              }
            }
            return JSON.stringify({status: items.length > 0 ? 'SUCCESS' : 'DOM_CHANGED', results: items});
          } catch (e) {
            return JSON.stringify({status: 'EXTRACTION_FAILED', error: String(e), results: []});
          }
        })();
    """.trimIndent()
}

object BingWebAdapter : SearchEngineAdapter {
    override val engineId = "bing"
    override val displayName = "Bing (Web)"
    override val adapterVersion = "1.0"

    override fun buildSearchUrl(query: String, languageCode: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return "https://www.bing.com/search?q=$encoded&setlang=$languageCode"
    }

    override val domExtractionScript: String = """
        (function() {
          try {
            var txt = (document.body ? document.body.innerText : '').toLowerCase();
            if (txt.indexOf('verify you are human') !== -1 || txt.indexOf('captcha') !== -1) {
              return JSON.stringify({status: 'CAPTCHA_REQUIRED', results: []});
            }
            var items = [];
            var nodes = document.querySelectorAll('li.b_algo, .b_algo');
            for (var i = 0; i < nodes.length && items.length < 10; i++) {
              var n = nodes[i];
              var a = n.querySelector('h2 a');
              if (!a) continue;
              var href = a.href || '';
              var title = (a.innerText || '').trim();
              var snipNode = n.querySelector('.b_caption p, p');
              var snippet = snipNode ? (snipNode.innerText || '').trim() : '';
              if (title && href.indexOf('http') === 0) {
                items.push({title: title, url: href, snippet: snippet});
              }
            }
            return JSON.stringify({status: items.length > 0 ? 'SUCCESS' : 'DOM_CHANGED', results: items});
          } catch (e) {
            return JSON.stringify({status: 'EXTRACTION_FAILED', error: String(e), results: []});
          }
        })();
    """.trimIndent()
}

object GoogleWebAdapter : SearchEngineAdapter {
    override val engineId = "google"
    override val displayName = "Google (Web)"
    override val adapterVersion = "1.0"

    override fun buildSearchUrl(query: String, languageCode: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return "https://www.google.com/search?q=$encoded&hl=$languageCode"
    }

    override val domExtractionScript: String = """
        (function() {
          try {
            var txt = (document.body ? document.body.innerText : '').toLowerCase();
            if (txt.indexOf('unusual traffic') !== -1 || txt.indexOf('recaptcha') !== -1 || document.querySelector('#captcha-form')) {
              return JSON.stringify({status: 'CAPTCHA_REQUIRED', results: []});
            }
            var items = [];
            var links = document.querySelectorAll('a h3');
            for (var i = 0; i < links.length && items.length < 10; i++) {
              var h3 = links[i];
              var a = h3.closest('a');
              if (!a) continue;
              var href = a.href || '';
              if (!href || href.indexOf('google.com/search') !== -1) continue;
              var title = (h3.innerText || '').trim();
              var container = a.closest('div[data-hveid], div.g, div');
              var snippet = container ? (container.innerText || '').replace(title, '').trim().slice(0, 260) : '';
              if (title && href.indexOf('http') === 0) {
                items.push({title: title, url: href, snippet: snippet});
              }
            }
            return JSON.stringify({status: items.length > 0 ? 'SUCCESS' : 'DOM_CHANGED', results: items});
          } catch (e) {
            return JSON.stringify({status: 'EXTRACTION_FAILED', error: String(e), results: []});
          }
        })();
    """.trimIndent()
}

/**
 * Web Research Engine with HTTPS-first DOM/HTML extraction, JS-heavy SPA rendering,
 * dynamic DOM automation (scroll/click/type/wait/extract), and strict SSRF/DNS/SSL enforcement.
 */
class WebViewResearchEngine(
    private val context: Context,
    private val governanceDao: GovernanceDao,
    private val allowOffscreenWebView: Boolean = false
) {
    companion object {
        @Volatile
        private var rendererCrashCount: Int = 0
        private const val MAX_RENDERER_CRASHES = 3
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val webViewMutex = Mutex()
    private val _sessionState = MutableStateFlow(WebViewSessionState())
    val sessionState: StateFlow<WebViewSessionState> = _sessionState.asStateFlow()

    @Volatile
    private var skipWebViewRenderer = !allowOffscreenWebView

    private fun canUseWebViewRenderer(): Boolean {
        return allowOffscreenWebView && !skipWebViewRenderer && rendererCrashCount < MAX_RENDERER_CRASHES
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .addInterceptor { chain ->
            var request = chain.request()
            val initialValid = SecurityGuards.validateWebUrl(request.url.toString())
            if (initialValid !is SecurityGuards.UrlValidationResult.Valid) {
                throw SecurityException("Blocked unsafe URL: $initialValid")
            }
            val dnsCheck = SecurityGuards.validatePublicResolvedIps(request.url.host)
            if (dnsCheck !is SecurityGuards.UrlValidationResult.Valid) {
                throw SecurityException("Blocked unsafe DNS resolution: $dnsCheck")
            }

            var response = chain.proceed(request)
            var hops = 0
            while (response.isRedirect && hops < 4) {
                val location = response.header("Location") ?: break
                val resolved = request.url.resolve(location)?.toString() ?: break
                val valid = SecurityGuards.validateWebUrl(resolved)
                if (valid !is SecurityGuards.UrlValidationResult.Valid) {
                    response.close()
                    throw SecurityException("Blocked unsafe redirect: $valid")
                }
                val redirectUri = URI(valid.normalizedUrl)
                val redirectDnsCheck = SecurityGuards.validatePublicResolvedIps(redirectUri.host.orEmpty())
                if (redirectDnsCheck !is SecurityGuards.UrlValidationResult.Valid) {
                    response.close()
                    throw SecurityException("Blocked unsafe redirect DNS: $redirectDnsCheck")
                }
                response.close()
                request = request.newBuilder().url(valid.normalizedUrl).build()
                response = chain.proceed(request)
                hops++
            }
            response
        }
        .build()

    private val adapters: List<SearchEngineAdapter> = listOf(
        DuckDuckGoAdapter,
        BingWebAdapter,
        GoogleWebAdapter
    )

    fun getAdapter(engineId: String): SearchEngineAdapter =
        adapters.firstOrNull { it.engineId.equals(engineId, ignoreCase = true) } ?: DuckDuckGoAdapter

    suspend fun searchWeb(
        query: String,
        preferredEngineId: String,
        languageCode: String = "en",
        maxResults: Int = 5
    ): Pair<ResearchStatus, List<SearchResultItem>> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return ResearchStatus.EXTRACTION_FAILED to emptyList()

        val cacheKey = sha256("search:$preferredEngineId:$languageCode:$cleanQuery")
        val cached = governanceDao.getValidCache(cacheKey)
        if (cached != null) {
            val list = parseCachedResults(cached.resultsJson, cached.engineId)
            if (list.isNotEmpty()) {
                return ResearchStatus.SUCCESS to list.take(maxResults)
            }
        }

        val orderedAdapters = buildList {
            val primary = getAdapter(preferredEngineId)
            add(primary)
            adapters.filter { it.engineId != primary.engineId }.forEach { add(it) }
        }

        var lastStatus: ResearchStatus = ResearchStatus.PARTIAL_RESULTS

        for (adapter in orderedAdapters) {
            val url = adapter.buildSearchUrl(cleanQuery, languageCode)
            var parsed = fetchSearchViaHttp(url, adapter.engineId, maxResults)
            lastStatus = parsed.first
            if (parsed.first == ResearchStatus.SSL_ERROR || parsed.first == ResearchStatus.CANCELLED) {
                return parsed
            }

            if (parsed.second.isEmpty() && canUseWebViewRenderer()) {
                val (status, jsonRaw) = loadAndEvaluateInWebView(
                    url = url,
                    engineId = adapter.engineId,
                    jsScript = adapter.domExtractionScript,
                    timeoutMs = 10_000L
                )
                if (status == ResearchStatus.SSL_ERROR || status == ResearchStatus.CANCELLED) {
                    return status to emptyList()
                }
                val domParsed = parseSearchJson(jsonRaw, adapter.engineId, maxResults)
                if (domParsed.second.isNotEmpty()) {
                    parsed = domParsed
                }
            }

            if (parsed.first == ResearchStatus.SUCCESS && parsed.second.isNotEmpty()) {
                governanceDao.putCache(
                    ResearchCacheEntity(
                        cacheKey = cacheKey,
                        engineId = adapter.engineId,
                        query = cleanQuery,
                        resultsJson = JSONArray(parsed.second.map { r ->
                            JSONObject()
                                .put("title", r.title)
                                .put("url", r.destinationUrl)
                                .put("snippet", r.snippet)
                                .put("domain", r.sourceDomain)
                        }).toString(),
                        expiresAt = System.currentTimeMillis() + 15 * 60 * 1000L
                    )
                )
                return parsed
            }
        }

        return lastStatus to emptyList()
    }

    suspend fun extractPage(url: String): ExtractedWebPage =
        extractPageDynamic(url = url, renderJs = false, waitForSelector = null, scrollSteps = 0, timeoutMs = 16_000L)

    suspend fun extractPageDynamic(
        url: String,
        renderJs: Boolean = false,
        waitForSelector: String? = null,
        scrollSteps: Int = 0,
        timeoutMs: Long = 18_000L
    ): ExtractedWebPage {
        val valid = SecurityGuards.validateWebUrl(url)
        val normalizedTarget = when (valid) {
            is SecurityGuards.UrlValidationResult.Valid -> valid.normalizedUrl
            is SecurityGuards.UrlValidationResult.Invalid -> return ExtractedWebPage(
                originalUrl = url,
                finalUrl = url,
                title = "",
                domain = "",
                mainText = "",
                headings = emptyList(),
                tablesJson = "[]",
                status = ResearchStatus.PAGE_BLOCKED,
                retrievedAt = System.currentTimeMillis(),
                contentHash = ""
            )
        }

        val forceWebView = renderJs || !waitForSelector.isNullOrBlank() || scrollSteps > 0
        var httpPage: ExtractedWebPage? = null
        if (!forceWebView) {
            val (parsedHttp, rawHtml) = extractPageViaHttpWithHtml(url, normalizedTarget)
            httpPage = parsedHttp
            if (parsedHttp.status == ResearchStatus.SUCCESS && !needsJsRendering(rawHtml, parsedHttp)) {
                return parsedHttp
            }
        }

        if (!canUseWebViewRenderer()) {
            return httpPage ?: ExtractedWebPage(
                originalUrl = url,
                finalUrl = normalizedTarget,
                title = "",
                domain = runCatching { URI(normalizedTarget).host.orEmpty() }.getOrDefault(""),
                mainText = "",
                headings = emptyList(),
                tablesJson = "[]",
                status = ResearchStatus.UNSUPPORTED_PAGE,
                retrievedAt = System.currentTimeMillis(),
                contentHash = ""
            )
        }

        val actions = buildList {
            if (!waitForSelector.isNullOrBlank()) {
                add(
                    WebAutomationAction(
                        type = "wait_for_selector",
                        selector = waitForSelector.trim(),
                        timeoutMs = minOf(8_000L, timeoutMs / 2)
                    )
                )
            } else {
                add(WebAutomationAction(type = "wait", ms = 900L))
            }
            val safeScrolls = scrollSteps.coerceIn(0, 5)
            repeat(safeScrolls) {
                add(WebAutomationAction(type = "scroll", direction = "down", pixels = 800))
                add(WebAutomationAction(type = "wait", ms = 650L))
            }
            add(WebAutomationAction(type = "extract"))
        }

        val dynamicPage = automatePage(
            url = normalizedTarget,
            actions = actions,
            timeoutMs = timeoutMs
        )
        if (dynamicPage.status == ResearchStatus.SUCCESS && dynamicPage.mainText.isNotBlank()) {
            return dynamicPage.copy(originalUrl = url)
        }
        return httpPage?.takeIf { it.mainText.isNotBlank() } ?: dynamicPage.copy(originalUrl = url)
    }

    suspend fun automatePage(
        url: String,
        actions: List<WebAutomationAction>,
        timeoutMs: Long = 22_000L
    ): ExtractedWebPage {
        val valid = SecurityGuards.validateWebUrl(url)
        val normalizedTarget = when (valid) {
            is SecurityGuards.UrlValidationResult.Valid -> valid.normalizedUrl
            is SecurityGuards.UrlValidationResult.Invalid -> return ExtractedWebPage(
                originalUrl = url,
                finalUrl = url,
                title = "",
                domain = "",
                mainText = "",
                headings = emptyList(),
                tablesJson = "[]",
                status = ResearchStatus.PAGE_BLOCKED,
                retrievedAt = System.currentTimeMillis(),
                contentHash = "",
                actionLogs = listOf("Blocked unsafe URL: ${valid.reason}")
            )
        }
        val targetDomain = runCatching { URI(normalizedTarget).host.orEmpty() }.getOrDefault("")
        if (!canUseWebViewRenderer()) {
            return ExtractedWebPage(
                originalUrl = url,
                finalUrl = normalizedTarget,
                title = "",
                domain = targetDomain,
                mainText = "",
                headings = emptyList(),
                tablesJson = "[]",
                status = ResearchStatus.UNSUPPORTED_PAGE,
                retrievedAt = System.currentTimeMillis(),
                contentHash = "",
                actionLogs = listOf("WebView renderer disabled or unavailable in current runtime.")
            )
        }

        val normalizedActions = if (actions.none { it.type.equals("extract", ignoreCase = true) }) {
            actions + WebAutomationAction(type = "extract")
        } else {
            actions
        }

        val (status, jsonRaw, logs) = runAutomationSessionInWebView(
            url = normalizedTarget,
            actions = normalizedActions,
            timeoutMs = timeoutMs.coerceIn(5_000L, 45_000L)
        )
        val obj = runCatching { JSONObject(jsonRaw) }.getOrNull()
        val domStatus = obj?.optString("status")?.let { s ->
            runCatching { ResearchStatus.valueOf(s) }.getOrNull()
        } ?: status
        val finalUrl = obj?.optString("finalUrl").orEmpty().ifBlank { normalizedTarget }
        val mainText = obj?.optString("mainText").orEmpty()
        val headingsArr = obj?.optJSONArray("headings")
        val headings = if (headingsArr != null) {
            (0 until headingsArr.length()).mapNotNull { headingsArr.optString(it).takeIf { s -> s.isNotBlank() } }
        } else emptyList()
        val tablesJson = obj?.optJSONArray("tables")?.toString() ?: "[]"
        val linksJson = obj?.optJSONArray("links")?.toString() ?: "[]"
        val domain = runCatching { URI(finalUrl).host.orEmpty() }.getOrDefault(targetDomain)

        return ExtractedWebPage(
            originalUrl = url,
            finalUrl = finalUrl,
            title = obj?.optString("title").orEmpty(),
            domain = domain,
            mainText = mainText,
            headings = headings,
            tablesJson = tablesJson,
            status = domStatus,
            retrievedAt = System.currentTimeMillis(),
            contentHash = if (mainText.isNotEmpty()) sha256(mainText) else "",
            linksJson = linksJson,
            actionLogs = logs,
            renderedViaJs = true
        )
    }

    internal fun needsJsRendering(html: String, parsed: ExtractedWebPage): Boolean {
        if (parsed.status != ResearchStatus.SUCCESS) return true
        if (parsed.mainText.length < 180) return true
        val lowerHtml = html.lowercase()
        val spaMarkers = listOf(
            "enable javascript",
            "you need to enable javascript",
            "id=\"__next\"",
            "id=\"root\"",
            "id=\"app\"",
            "data-reactroot",
            "ng-version"
        )
        return parsed.mainText.length < 600 && spaMarkers.any { it in lowerHtml }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun loadAndEvaluateInWebView(
        url: String,
        engineId: String,
        jsScript: String,
        timeoutMs: Long
    ): Pair<ResearchStatus, String> {
        return webViewMutex.withLock {
            val result = withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { cont ->
                        var webView: WebView? = null
                        var settled = false
                        var destroyed = false

                        fun destroySafely(wv: WebView?) {
                            if (destroyed || wv == null) return
                            destroyed = true
                            runCatching {
                                wv.stopLoading()
                                wv.webChromeClient = null
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                wv.removeAllViews()
                                wv.destroy()
                            }
                        }

                        fun finish(status: ResearchStatus, payload: String) {
                            if (settled) return
                            settled = true
                            _sessionState.value = _sessionState.value.copy(
                                isActive = false,
                                lastStatus = status,
                                progress = 100
                            )
                            val target = webView
                            webView = null
                            mainHandler.post { destroySafely(target) }
                            if (cont.isActive) cont.resume(status to payload)
                        }

                        try {
                            val wv = WebView(context.applicationContext)
                            webView = wv
                            configureSafeWebViewSettings(wv)

                            _sessionState.value = WebViewSessionState(
                                isActive = true,
                                currentUrl = url,
                                engineId = engineId,
                                progress = 10,
                                lastMessage = "Loading in isolated WebView"
                            )

                            wv.webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    if (!settled) {
                                        _sessionState.value = _sessionState.value.copy(progress = newProgress)
                                    }
                                }
                            }

                            wv.webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
                                    if (!settled) {
                                        _sessionState.value = _sessionState.value.copy(
                                            currentUrl = startedUrl ?: url
                                        )
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    val check = SecurityGuards.validateWebUrl(target)
                                    return check is SecurityGuards.UrlValidationResult.Invalid
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    finish(ResearchStatus.SSL_ERROR, "{}")
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        finish(ResearchStatus.NETWORK_ERROR, "{}")
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    rendererCrashCount++
                                    Log.w("WebViewResearchEngine", "WebView renderer gone (didCrash=${detail?.didCrash()}, count=$rendererCrashCount)")
                                    finish(ResearchStatus.EXTRACTION_FAILED, "{}")
                                    return true
                                }

                                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                    if (settled || destroyed) return
                                    _sessionState.value = _sessionState.value.copy(
                                        currentUrl = finishedUrl ?: url,
                                        pageTitle = view?.title.orEmpty()
                                    )
                                    mainHandler.postDelayed({
                                        if (settled || destroyed) return@postDelayed
                                        val activeView = webView ?: return@postDelayed
                                        activeView.evaluateJavascript(jsScript) { rawValue ->
                                            val unquoted = unquoteJsResult(rawValue)
                                            finish(ResearchStatus.SUCCESS, unquoted)
                                        }
                                    }, 900L)
                                }
                            }

                            cont.invokeOnCancellation {
                                val target = webView
                                webView = null
                                mainHandler.post { destroySafely(target) }
                            }
                            wv.loadUrl(url)
                        } catch (e: Exception) {
                            Log.w("WebViewResearchEngine", "WebView initialization failed", e)
                            finish(ResearchStatus.EXTRACTION_FAILED, "{}")
                        }
                    }
                }
            }
            result ?: (ResearchStatus.TIMEOUT to "{}")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runAutomationSessionInWebView(
        url: String,
        actions: List<WebAutomationAction>,
        timeoutMs: Long
    ): Triple<ResearchStatus, String, List<String>> = webViewMutex.withLock {
        val actionLogs = mutableListOf<String>()
        val result = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    var webView: WebView? = null
                    var settled = false
                    var destroyed = false
                    var pageLoadTriggered = false

                    fun destroySafely(wv: WebView?) {
                        if (destroyed || wv == null) return
                        destroyed = true
                        runCatching {
                            wv.stopLoading()
                            wv.webChromeClient = null
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            wv.removeAllViews()
                            wv.destroy()
                        }
                    }

                    fun finish(status: ResearchStatus, payload: String) {
                        if (settled) return
                        settled = true
                        _sessionState.value = _sessionState.value.copy(
                            isActive = false,
                            lastStatus = status,
                            progress = 100,
                            lastMessage = actionLogs.lastOrNull().orEmpty()
                        )
                        val target = webView
                        webView = null
                        mainHandler.post { destroySafely(target) }
                        if (cont.isActive) cont.resume(Triple(status, payload, actionLogs.toList()))
                    }

                    fun runStep(idx: Int, lastExtractPayload: String) {
                        if (settled || destroyed) return
                        val activeView = webView
                        if (activeView == null) {
                            finish(ResearchStatus.EXTRACTION_FAILED, lastExtractPayload)
                            return
                        }
                        if (idx >= actions.size) {
                            finish(ResearchStatus.SUCCESS, lastExtractPayload)
                            return
                        }
                        val act = actions[idx]
                        val type = act.type.lowercase().trim()
                        _sessionState.value = _sessionState.value.copy(
                            currentUrl = activeView.url ?: url,
                            pageTitle = activeView.title.orEmpty(),
                            lastMessage = "WebView action ${idx + 1}/${actions.size}: $type"
                        )

                        when (type) {
                            "wait" -> {
                                val waitMs = act.ms.coerceIn(100L, 10_000L)
                                actionLogs.add("wait(${waitMs}ms)")
                                mainHandler.postDelayed({ runStep(idx + 1, lastExtractPayload) }, waitMs)
                            }
                            "wait_for_selector" -> {
                                val sel = act.selector.trim()
                                if (sel.isEmpty()) {
                                    actionLogs.add("wait_for_selector(skipped: empty selector)")
                                    runStep(idx + 1, lastExtractPayload)
                                    return
                                }
                                val deadline = System.currentTimeMillis() + act.timeoutMs.coerceIn(500L, 15_000L)
                                fun pollSelector() {
                                    if (settled || destroyed) return
                                    val wvNow = webView ?: return
                                    val checkJs = "(function(){return !!document.querySelector(${JSONObject.quote(sel)});})();"
                                    wvNow.evaluateJavascript(checkJs) { raw ->
                                        if (raw == "true") {
                                            actionLogs.add("wait_for_selector($sel): found")
                                            runStep(idx + 1, lastExtractPayload)
                                        } else if (System.currentTimeMillis() >= deadline) {
                                            actionLogs.add("wait_for_selector($sel): timeout")
                                            runStep(idx + 1, lastExtractPayload)
                                        } else {
                                            mainHandler.postDelayed({ pollSelector() }, 250L)
                                        }
                                    }
                                }
                                pollSelector()
                            }
                            "scroll" -> {
                                val dir = act.direction.lowercase().trim()
                                val px = act.pixels.coerceIn(50, 5000)
                                val sel = act.selector.trim()
                                val scrollJs = """
                                    (function(){
                                      var sel = ${JSONObject.quote(sel)};
                                      if (sel) {
                                        var el = document.querySelector(sel);
                                        if (el && el.scrollIntoView) { el.scrollIntoView({behavior:'instant', block:'center'}); return 'scrolled_to:' + sel; }
                                      }
                                      var dir = ${JSONObject.quote(dir)};
                                      if (dir === 'top') { window.scrollTo(0, 0); return 'scroll_top'; }
                                      if (dir === 'bottom') { window.scrollTo(0, document.body ? document.body.scrollHeight : 10000); return 'scroll_bottom'; }
                                      if (dir === 'up') { window.scrollBy(0, -$px); return 'scroll_up:$px'; }
                                      window.scrollBy(0, $px);
                                      return 'scroll_down:$px';
                                    })();
                                """.trimIndent()
                                activeView.evaluateJavascript(scrollJs) { raw ->
                                    actionLogs.add(unquoteJsResult(raw))
                                    mainHandler.postDelayed({ runStep(idx + 1, lastExtractPayload) }, 350L)
                                }
                            }
                            "click" -> {
                                val sel = act.selector.trim()
                                val txt = act.textContains.trim()
                                val clickJs = """
                                    (function(){
                                      var sel = ${JSONObject.quote(sel)};
                                      var txt = ${JSONObject.quote(txt)}.toLowerCase();
                                      var target = sel ? document.querySelector(sel) : null;
                                      if (!target && txt) {
                                        var candidates = document.querySelectorAll('a, button, [role="button"], input[type="submit"], input[type="button"], summary, label');
                                        for (var i = 0; i < candidates.length; i++) {
                                          var c = candidates[i];
                                          var label = ((c.innerText || c.textContent || c.value || c.getAttribute('aria-label') || '') + '').toLowerCase().trim();
                                          if (label.indexOf(txt) !== -1) { target = c; break; }
                                        }
                                      }
                                      if (!target) return JSON.stringify({ok:false, msg:'click target not found'});
                                      if (target.scrollIntoView) target.scrollIntoView({block:'center'});
                                      target.click();
                                      return JSON.stringify({ok:true, msg:'clicked:' + (target.tagName || '')});
                                    })();
                                """.trimIndent()
                                activeView.evaluateJavascript(clickJs) { raw ->
                                    actionLogs.add(unquoteJsResult(raw))
                                    mainHandler.postDelayed({ runStep(idx + 1, lastExtractPayload) }, 800L)
                                }
                            }
                            "type" -> {
                                val sel = act.selector.trim()
                                val inputVal = act.text
                                val doSubmit = act.submit
                                val typeJs = """
                                    (function(){
                                      var sel = ${JSONObject.quote(sel)};
                                      var val = ${JSONObject.quote(inputVal)};
                                      var el = sel ? document.querySelector(sel) : document.querySelector('input:not([type="hidden"]), textarea');
                                      if (!el) return JSON.stringify({ok:false, msg:'input element not found'});
                                      el.focus();
                                      var proto = el.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                                      var setter = Object.getOwnPropertyDescriptor(proto, 'value');
                                      if (setter && setter.set) { setter.set.call(el, val); } else { el.value = val; }
                                      el.dispatchEvent(new Event('input', {bubbles:true}));
                                      el.dispatchEvent(new Event('change', {bubbles:true}));
                                      if (${if (doSubmit) "true" else "false"}) {
                                        if (el.form && el.form.requestSubmit) { el.form.requestSubmit(); }
                                        else if (el.form && el.form.submit) { el.form.submit(); }
                                        else {
                                          el.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true}));
                                        }
                                      }
                                      return JSON.stringify({ok:true, msg:'typed:' + val.length + ' chars'});
                                    })();
                                """.trimIndent()
                                activeView.evaluateJavascript(typeJs) { raw ->
                                    actionLogs.add(unquoteJsResult(raw))
                                    mainHandler.postDelayed({ runStep(idx + 1, lastExtractPayload) }, if (doSubmit) 1100L else 350L)
                                }
                            }
                            "extract" -> {
                                activeView.evaluateJavascript(buildRichDomExtractionScript()) { raw ->
                                    val unquoted = unquoteJsResult(raw)
                                    actionLogs.add("extract(done)")
                                    runStep(idx + 1, unquoted)
                                }
                            }
                            else -> {
                                actionLogs.add("unknown_action($type)")
                                runStep(idx + 1, lastExtractPayload)
                            }
                        }
                    }

                    try {
                        val wv = WebView(context.applicationContext)
                        webView = wv
                        configureSafeWebViewSettings(wv)

                        _sessionState.value = WebViewSessionState(
                            isActive = true,
                            currentUrl = url,
                            engineId = "webview_automation",
                            progress = 10,
                            lastMessage = "Loading dynamic page in WebView"
                        )

                        wv.webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                if (!settled) {
                                    _sessionState.value = _sessionState.value.copy(progress = newProgress)
                                }
                            }
                        }

                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
                                if (!settled) {
                                    _sessionState.value = _sessionState.value.copy(
                                        currentUrl = startedUrl ?: url
                                    )
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                val check = SecurityGuards.validateWebUrl(target)
                                return check is SecurityGuards.UrlValidationResult.Invalid
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                handler?.cancel()
                                finish(ResearchStatus.SSL_ERROR, "{}")
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    finish(ResearchStatus.NETWORK_ERROR, "{}")
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                rendererCrashCount++
                                Log.w("WebViewResearchEngine", "WebView renderer gone during automation (count=$rendererCrashCount)")
                                finish(ResearchStatus.EXTRACTION_FAILED, "{}")
                                return true
                            }

                            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                if (settled || destroyed || pageLoadTriggered) return
                                pageLoadTriggered = true
                                _sessionState.value = _sessionState.value.copy(
                                    currentUrl = finishedUrl ?: url,
                                    pageTitle = view?.title.orEmpty()
                                )
                                mainHandler.postDelayed({ runStep(0, "{}") }, 600L)
                            }
                        }

                        cont.invokeOnCancellation {
                            val target = webView
                            webView = null
                            mainHandler.post { destroySafely(target) }
                        }
                        wv.loadUrl(url)
                    } catch (e: Exception) {
                        Log.w("WebViewResearchEngine", "WebView automation init failed", e)
                        finish(ResearchStatus.EXTRACTION_FAILED, "{}")
                    }
                }
            }
        }
        result ?: Triple(ResearchStatus.TIMEOUT, "{}", actionLogs + "session_timeout")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureSafeWebViewSettings(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportZoom(false)
            userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36"
        }
        runCatching {
            wv.onResume()
            wv.resumeTimers()
        }
    }

    private fun buildRichDomExtractionScript(): String = """
        (function() {
          try {
            var txt = (document.body ? document.body.innerText : '');
            var lower = txt.toLowerCase();
            if (lower.indexOf('captcha') !== -1 && txt.length < 1200) {
              return JSON.stringify({status: 'CAPTCHA_REQUIRED'});
            }
            if (document.querySelector('input[type="password"]') && txt.length < 800) {
              return JSON.stringify({status: 'LOGIN_REQUIRED'});
            }
            var headings = [];
            document.querySelectorAll('h1, h2, h3').forEach(function(h) {
              var t = (h.innerText || '').trim();
              if (t && headings.length < 25) headings.push(t);
            });
            var tables = [];
            document.querySelectorAll('table').forEach(function(tbl) {
              if (tables.length >= 5) return;
              var rows = [];
              tbl.querySelectorAll('tr').forEach(function(tr) {
                if (rows.length >= 20) return;
                var cells = [];
                tr.querySelectorAll('th, td').forEach(function(c) {
                  cells.push((c.innerText || '').trim());
                });
                if (cells.length > 0) rows.push(cells);
              });
              if (rows.length > 0) tables.push(rows);
            });
            var links = [];
            var seenHref = {};
            document.querySelectorAll('a[href^="http"]').forEach(function(a) {
              if (links.length >= 25) return;
              var href = a.href || '';
              var label = (a.innerText || a.getAttribute('aria-label') || '').trim();
              if (href && label && !seenHref[href]) {
                seenHref[href] = true;
                links.push({text: label.slice(0, 120), url: href});
              }
            });
            var root = document.querySelector('main, article, [role="main"]') || document.body;
            var mainText = (root ? root.innerText : txt).replace(/\n{3,}/g, '\n\n').trim().slice(0, 22000);
            return JSON.stringify({
              status: mainText.length > 40 ? 'SUCCESS' : 'EXTRACTION_FAILED',
              title: document.title || '',
              finalUrl: window.location.href || '',
              mainText: mainText,
              headings: headings,
              tables: tables,
              links: links
            });
          } catch (e) {
            return JSON.stringify({status: 'EXTRACTION_FAILED', error: String(e)});
          }
        })();
    """.trimIndent()

    private suspend fun fetchSearchViaHttp(
        searchUrl: String,
        engineId: String,
        maxResults: Int
    ): Pair<ResearchStatus, List<SearchResultItem>> = withContext(Dispatchers.IO) {
        val valid = SecurityGuards.validateWebUrl(searchUrl)
        if (valid !is SecurityGuards.UrlValidationResult.Valid) {
            return@withContext ResearchStatus.PAGE_BLOCKED to emptyList()
        }
        try {
            _sessionState.value = WebViewSessionState(
                isActive = true,
                currentUrl = valid.normalizedUrl,
                engineId = engineId,
                progress = 35,
                lastMessage = "Searching via HTTPS engine"
            )
            val req = Request.Builder()
                .url(valid.normalizedUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403 || resp.code == 429) {
                    _sessionState.value = _sessionState.value.copy(
                        isActive = false,
                        progress = 100,
                        lastStatus = ResearchStatus.PAGE_BLOCKED,
                        lastMessage = "HTTP ${resp.code} blocked"
                    )
                    return@withContext ResearchStatus.PAGE_BLOCKED to emptyList()
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                resp.body?.string().orEmpty().take(500_000)
            }
            val parsed = parseSearchHtml(html, engineId, maxResults)
            _sessionState.value = _sessionState.value.copy(
                isActive = false,
                progress = 100,
                lastStatus = parsed.first,
                lastMessage = "Completed (${parsed.second.size} results)"
            )
            parsed
        } catch (e: SSLException) {
            _sessionState.value = _sessionState.value.copy(
                isActive = false,
                progress = 100,
                lastStatus = ResearchStatus.SSL_ERROR,
                lastMessage = e.localizedMessage ?: "SSL error"
            )
            ResearchStatus.SSL_ERROR to emptyList()
        } catch (e: SocketTimeoutException) {
            _sessionState.value = _sessionState.value.copy(
                isActive = false,
                progress = 100,
                lastStatus = ResearchStatus.TIMEOUT,
                lastMessage = "Request timed out"
            )
            ResearchStatus.TIMEOUT to emptyList()
        } catch (e: SecurityException) {
            _sessionState.value = _sessionState.value.copy(
                isActive = false,
                progress = 100,
                lastStatus = ResearchStatus.PAGE_BLOCKED,
                lastMessage = e.localizedMessage ?: "Blocked"
            )
            ResearchStatus.PAGE_BLOCKED to emptyList()
        } catch (_: Exception) {
            _sessionState.value = _sessionState.value.copy(
                isActive = false,
                progress = 100,
                lastStatus = ResearchStatus.NETWORK_ERROR,
                lastMessage = "Network error"
            )
            ResearchStatus.NETWORK_ERROR to emptyList()
        }
    }

    private suspend fun extractPageViaHttpWithHtml(
        originalUrl: String,
        normalizedTarget: String
    ): Pair<ExtractedWebPage, String> = withContext(Dispatchers.IO) {
        val targetDomain = runCatching { URI(normalizedTarget).host.orEmpty() }.getOrDefault("")
        try {
            _sessionState.value = WebViewSessionState(
                isActive = true,
                currentUrl = normalizedTarget,
                engineId = "https",
                progress = 35,
                lastMessage = "Extracting webpage via HTTPS"
            )
            val req = Request.Builder()
                .url(normalizedTarget)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    val status = ResearchStatus.PAGE_BLOCKED
                    _sessionState.value = _sessionState.value.copy(isActive = false, progress = 100, lastStatus = status)
                    return@withContext ExtractedWebPage(
                        originalUrl = originalUrl,
                        finalUrl = resp.request.url.toString(),
                        title = "",
                        domain = targetDomain,
                        mainText = "",
                        headings = emptyList(),
                        tablesJson = "[]",
                        status = status,
                        retrievedAt = System.currentTimeMillis(),
                        contentHash = ""
                    ) to ""
                }
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val finalUrl = resp.request.url.toString()
                val html = resp.body?.string().orEmpty().take(500_000)
                val parsed = parsePageHtml(html, originalUrl, finalUrl)
                _sessionState.value = _sessionState.value.copy(
                    isActive = false,
                    currentUrl = finalUrl,
                    pageTitle = parsed.title,
                    progress = 100,
                    lastStatus = parsed.status,
                    lastMessage = "Extracted ${parsed.mainText.length} chars"
                )
                parsed to html
            }
        } catch (_: SSLException) {
            _sessionState.value = _sessionState.value.copy(isActive = false, progress = 100, lastStatus = ResearchStatus.SSL_ERROR)
            ExtractedWebPage(originalUrl, normalizedTarget, "", targetDomain, "", emptyList(), "[]", ResearchStatus.SSL_ERROR, System.currentTimeMillis(), "") to ""
        } catch (_: SocketTimeoutException) {
            _sessionState.value = _sessionState.value.copy(isActive = false, progress = 100, lastStatus = ResearchStatus.TIMEOUT)
            ExtractedWebPage(originalUrl, normalizedTarget, "", targetDomain, "", emptyList(), "[]", ResearchStatus.TIMEOUT, System.currentTimeMillis(), "") to ""
        } catch (_: SecurityException) {
            _sessionState.value = _sessionState.value.copy(isActive = false, progress = 100, lastStatus = ResearchStatus.PAGE_BLOCKED)
            ExtractedWebPage(originalUrl, normalizedTarget, "", targetDomain, "", emptyList(), "[]", ResearchStatus.PAGE_BLOCKED, System.currentTimeMillis(), "") to ""
        } catch (_: Exception) {
            _sessionState.value = _sessionState.value.copy(isActive = false, progress = 100, lastStatus = ResearchStatus.NETWORK_ERROR)
            ExtractedWebPage(originalUrl, normalizedTarget, "", targetDomain, "", emptyList(), "[]", ResearchStatus.NETWORK_ERROR, System.currentTimeMillis(), "") to ""
        }
    }

    internal fun unwrapSearchRedirectUrl(rawHrefInput: String): String =
        HtmlResearchParser.unwrapSearchRedirectUrl(rawHrefInput)

    internal fun parseSearchHtml(
        html: String,
        engineId: String,
        maxResults: Int
    ): Pair<ResearchStatus, List<SearchResultItem>> =
        HtmlResearchParser.parseSearchHtml(html, engineId, maxResults)

    internal fun parsePageHtml(
        html: String,
        originalUrl: String,
        finalUrl: String
    ): ExtractedWebPage =
        HtmlResearchParser.parsePageHtml(html, originalUrl, finalUrl)

    private fun unquoteJsResult(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return "{}"
        return runCatching {
            org.json.JSONTokener(raw).nextValue()?.toString() ?: raw
        }.getOrDefault(raw)
    }

    private fun parseSearchJson(
        rawJson: String,
        engineId: String,
        maxResults: Int
    ): Pair<ResearchStatus, List<SearchResultItem>> {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return ResearchStatus.EXTRACTION_FAILED to emptyList()
        val statusStr = obj.optString("status", "EXTRACTION_FAILED")
        val status = runCatching { ResearchStatus.valueOf(statusStr) }.getOrDefault(ResearchStatus.EXTRACTION_FAILED)
        val arr = obj.optJSONArray("results") ?: return status to emptyList()

        val seenUrls = mutableSetOf<String>()
        val list = mutableListOf<SearchResultItem>()
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            if (list.size >= maxResults) break
            val item = arr.optJSONObject(i) ?: continue
            val rawUrl = item.optString("url").trim()
            val check = SecurityGuards.validateWebUrl(rawUrl)
            if (check !is SecurityGuards.UrlValidationResult.Valid) continue
            val canonical = check.normalizedUrl.substringBefore("#")
            if (!seenUrls.add(canonical)) continue
            val domain = runCatching { URI(canonical).host.orEmpty() }.getOrDefault("")
            list.add(
                SearchResultItem(
                    resultId = "${engineId}_${list.size + 1}",
                    engineId = engineId,
                    title = item.optString("title").trim(),
                    destinationUrl = canonical,
                    displayedUrl = canonical.take(72),
                    snippet = item.optString("snippet").trim(),
                    sourceDomain = domain,
                    rank = list.size + 1,
                    retrievedAt = now,
                    extractionConfidence = "DOM_VERIFIED"
                )
            )
        }
        return status to list
    }

    private fun parseCachedResults(json: String, engineId: String): List<SearchResultItem> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val now = System.currentTimeMillis()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url")
            if (url.isBlank()) return@mapNotNull null
            SearchResultItem(
                resultId = "${engineId}_cache_${i + 1}",
                engineId = engineId,
                title = o.optString("title"),
                destinationUrl = url,
                displayedUrl = url.take(72),
                snippet = o.optString("snippet"),
                sourceDomain = o.optString("domain"),
                rank = i + 1,
                retrievedAt = now,
                extractionConfidence = "CACHED_DOM"
            )
        }
    }

    private fun sha256(text: String): String = HtmlResearchParser.sha256(text)
}

internal object HtmlResearchParser {
    fun unwrapSearchRedirectUrl(rawHrefInput: String): String {
        var rawHref = decodeHtmlEntities(rawHrefInput.trim())
        if (rawHref.startsWith("//")) rawHref = "https:$rawHref"
        if (rawHref.contains("duckduckgo.com/l/?") && rawHref.contains("uddg=")) {
            val extracted = rawHref.substringAfter("uddg=").substringBefore("&")
            rawHref = runCatching { URLDecoder.decode(extracted, "UTF-8") }.getOrDefault(rawHref)
        } else if (rawHref.contains("bing.com/ck/a") && rawHref.contains("u=")) {
            val encoded = rawHref.substringAfter("u=").substringBefore("&")
            val payload = if (encoded.startsWith("a1")) encoded.drop(2) else encoded
            if (payload.isNotBlank()) {
                val decodedUrl = runCatching {
                    val padded = when (payload.length % 4) {
                        2 -> "$payload=="
                        3 -> "$payload="
                        else -> payload
                    }
                    String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
                }.getOrNull()
                if (!decodedUrl.isNullOrBlank() && decodedUrl.startsWith("http")) {
                    rawHref = decodedUrl
                }
            }
        }
        return rawHref
    }

    fun parseSearchHtml(
        html: String,
        engineId: String,
        maxResults: Int
    ): Pair<ResearchStatus, List<SearchResultItem>> {
        if (html.isBlank()) return ResearchStatus.EXTRACTION_FAILED to emptyList()
        val lower = html.lowercase()
        if (lower.contains("unusual traffic") ||
            lower.contains("verify you are human") ||
            lower.contains("anomaly.js") ||
            lower.contains("complete the following challenge")
        ) {
            return ResearchStatus.CAPTCHA_REQUIRED to emptyList()
        }
        val anchorRegex = Regex(
            """<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            """<(?:a|p|div|span)\b[^>]*class\s*=\s*["'][^"']*(?:result__snippet|b_caption|st)[^"']*["'][^>]*>(.*?)</(?:a|p|div|span)>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val seenUrls = mutableSetOf<String>()
        val results = mutableListOf<SearchResultItem>()
        val now = System.currentTimeMillis()
        for (match in anchorRegex.findAll(html)) {
            if (results.size >= maxResults) break
            val rawHref = unwrapSearchRedirectUrl(match.groupValues[1])
            if (!rawHref.startsWith("http")) continue
            if (rawHref.contains("duckduckgo.com") ||
                rawHref.contains("google.com/search") ||
                rawHref.contains("bing.com/aclick") ||
                rawHref.contains("bing.com/ck/a") ||
                rawHref.contains("microsoft.com/en-us/privacy")
            ) continue
            val valid = SecurityGuards.validateWebUrl(rawHref)
            if (valid !is SecurityGuards.UrlValidationResult.Valid) continue
            val title = stripHtmlTags(match.groupValues[2]).trim()
            if (title.length < 4) continue
            val canonical = valid.normalizedUrl.substringBefore("#")
            if (!seenUrls.add(canonical)) continue

            val trailingWindow = html.substring(
                match.range.last + 1,
                minOf(html.length, match.range.last + 1200)
            )
            val snippet = snippetRegex.find(trailingWindow)
                ?.groupValues?.getOrNull(1)
                ?.let { stripHtmlTags(it).trim().take(280) }
                .orEmpty()

            val domain = runCatching { URI(canonical).host.orEmpty() }.getOrDefault("")
            results.add(
                SearchResultItem(
                    resultId = "${engineId}_http_${results.size + 1}",
                    engineId = engineId,
                    title = title.take(180),
                    destinationUrl = canonical,
                    displayedUrl = canonical.take(72),
                    snippet = snippet,
                    sourceDomain = domain,
                    rank = results.size + 1,
                    retrievedAt = now,
                    extractionConfidence = "HTTPS_HTML_VERIFIED"
                )
            )
        }
        val status = if (results.isNotEmpty()) ResearchStatus.SUCCESS else ResearchStatus.DOM_CHANGED
        return status to results
    }

    fun parsePageHtml(
        html: String,
        originalUrl: String,
        finalUrl: String
    ): ExtractedWebPage {
        val domain = runCatching { URI(finalUrl).host.orEmpty() }.getOrDefault("")
        val now = System.currentTimeMillis()
        if (html.isBlank()) {
            return ExtractedWebPage(originalUrl, finalUrl, "", domain, "", emptyList(), "[]", ResearchStatus.EXTRACTION_FAILED, now, "")
        }

        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { stripHtmlTags(it).trim() }.orEmpty()

        val strippedAll = html
            .replace(Regex("""<script\b[^>]*>.*?</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("""<style\b[^>]*>.*?</style>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("""<noscript\b[^>]*>.*?</noscript>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("""<svg\b[^>]*>.*?</svg>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")

        val headings = Regex("""<h[1-3][^>]*>(.*?)</h[1-3]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(strippedAll).map { stripHtmlTags(it.groupValues[1]).trim() }.filter { it.isNotBlank() }.take(25).toList()

        val tablesJson = extractHtmlTablesJson(strippedAll)

        val mainRegion = Regex("""<(?:main|article)\b[^>]*>(.*?)</(?:main|article)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(strippedAll)?.groupValues?.getOrNull(1)
        val contentSource = if (!mainRegion.isNullOrBlank() && stripHtmlTags(mainRegion).trim().length > 100) {
            mainRegion
        } else {
            strippedAll
        }

        val structured = contentSource
            .replace(Regex("""<(p|div|br|li|tr|h[1-6])[^>]*>""", RegexOption.IGNORE_CASE), "\n")
        val text = stripHtmlTags(structured).replace(Regex("""\n{3,}"""), "\n\n").trim().take(18_000)

        val lowerText = text.lowercase()
        val status = when {
            lowerText.contains("captcha") && text.length < 1200 -> ResearchStatus.CAPTCHA_REQUIRED
            html.contains("""type="password"""", ignoreCase = true) && text.length < 800 -> ResearchStatus.LOGIN_REQUIRED
            text.length > 50 -> ResearchStatus.SUCCESS
            else -> ResearchStatus.EXTRACTION_FAILED
        }
        return ExtractedWebPage(
            originalUrl = originalUrl,
            finalUrl = finalUrl,
            title = title,
            domain = domain,
            mainText = text,
            headings = headings,
            tablesJson = tablesJson,
            status = status,
            retrievedAt = now,
            contentHash = if (text.isNotEmpty()) sha256(text) else ""
        )
    }

    fun extractHtmlTablesJson(html: String): String {
        val tableRegex = Regex("""<table\b[^>]*>(.*?)</table>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val rowRegex = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val cellRegex = Regex("""<t[hd]\b[^>]*>(.*?)</t[hd]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        val tablesArr: KxJsonArray = buildJsonArray {
            for (tableMatch in tableRegex.findAll(html).take(5)) {
                val tableBody = tableMatch.groupValues[1]
                val rowsList = mutableListOf<List<String>>()
                for (rowMatch in rowRegex.findAll(tableBody).take(20)) {
                    val cells = cellRegex.findAll(rowMatch.groupValues[1])
                        .map { stripHtmlTags(it.groupValues[1]).trim() }
                        .toList()
                    if (cells.isNotEmpty()) {
                        rowsList.add(cells)
                    }
                }
                if (rowsList.isNotEmpty()) {
                    add(
                        buildJsonArray {
                            rowsList.forEach { row ->
                                add(buildJsonArray { row.forEach { cell -> add(JsonPrimitive(cell)) } })
                            }
                        }
                    )
                }
            }
        }
        return tablesArr.toString()
    }

    private fun stripHtmlTags(raw: String): String {
        val noTags = raw.replace(Regex("""<[^>]+>"""), " ")
        return decodeHtmlEntities(noTags).replace(Regex("""[ \t]+"""), " ")
    }

    fun decodeHtmlEntities(input: String): String {
        val named = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&ndash;", "-")
            .replace("&mdash;", "—")
            .replace("&lsquo;", "‘")
            .replace("&rsquo;", "’")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")
        return Regex("""&#(x?[0-9a-fA-F]+);""").replace(named) { m ->
            val raw = m.groupValues[1]
            val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                raw.drop(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                m.value
            }
        }
    }

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

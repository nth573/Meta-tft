package vn.metatft.coach

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.Toast
import org.json.JSONArray
import java.io.ByteArrayInputStream

object MetaWebHelper {
    private val AD_HOSTS = listOf(
        "googlesyndication.com",
        "doubleclick.net",
        "googleadservices.com",
        "adservice.google.",
        "amazon-adsystem.com",
        "adnxs.com",
        "pubmatic.com",
        "rubiconproject.com",
        "criteo.com",
        "outbrain.com",
        "taboola.com",
        "nitropay.com",
        "snigelweb.com",
        "googletagmanager.com",
        "google-analytics.com",
        "primis.tech",
        "playwire.com",
        "intergi.com",
        "vdo.ai"
    )

    private const val CLEAN_UI_JS = """
        (function() {
            if (!document.getElementById('nth-clean-css')) {
                var style = document.createElement('style');
                style.id = 'nth-clean-css';
                style.innerHTML = `
                    .ad-container, .ad-wrapper, [id*="ad-"], [class*="AdBanner"],
                    [class*="adContainer"], [class*="AppAdvert"], [class*="PatreonBanner"],
                    [class*="Footer"], footer, ins.adsbygoogle,
                    [id*="primis"], [class*="primis"], [id*="playwire"], [class*="playwire"],
                    [class*="VideoAd"], [class*="StickyVideo"], [id*="video-ad"] {
                        display: none !important;
                        height: 0 !important;
                        overflow: hidden !important;
                    }
                    body { background-color: #070C18 !important; }
                `;
                document.head.appendChild(style);
            }
            if (!window.__nthClipHooked && navigator.clipboard) {
                window.__nthClipHooked = true;
                var origWrite = navigator.clipboard.writeText.bind(navigator.clipboard);
                navigator.clipboard.writeText = function(txt) {
                    try { AndroidBridge.copyText(txt); } catch (e) {}
                    return origWrite(txt).catch(function() { return Promise.resolve(); });
                };
            }
            if (location.pathname.indexOf('augments') !== -1 && !window.__nthAugTimer) {
                var tries = 0;
                window.__nthAugTimer = setInterval(function() {
                    tries++;
                    try {
                        var rows = document.querySelectorAll('table tbody tr, [class*="TableRow"], [class*="augmentRow"], [role="row"]');
                        var out = [];
                        rows.forEach(function(r) {
                            var txt = (r.innerText || '').trim().split(/\n+/).map(function(s){return s.trim();}).filter(Boolean);
                            if (txt.length >= 2) {
                                var tier = txt.find(function(s){ return /^[SABCD]$/.test(s); }) || '';
                                var name = txt.find(function(s){ return s.length > 2 && !/^[SABCD]$/.test(s) && !/^\d/.test(s) && !/%$/.test(s); }) || '';
                                var avgStr = txt.find(function(s){ return /^\d\.\d{1,2}$/.test(s); }) || '4.30';
                                if (name && tier) out.push([name, tier, parseFloat(avgStr)]);
                            }
                        });
                        if (out.length >= 10) {
                            clearInterval(window.__nthAugTimer);
                            window.__nthAugTimer = null;
                            AndroidBridge.syncAugments(JSON.stringify(out));
                        } else if (tries >= 8) {
                            clearInterval(window.__nthAugTimer);
                            window.__nthAugTimer = null;
                        }
                    } catch (e) {}
                }, 1500);
            }
        })();
    """

    class JsBridge(private val context: Context) {
        @JavascriptInterface
        fun copyText(text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("MetaTFT", text))
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(context, "Đã copy mã đội hình!", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun syncAugments(jsonArrayStr: String) {
            try {
                val arr = JSONArray(jsonArrayStr)
                val list = ArrayList<Triple<String, String, Double>>(arr.length())
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONArray(i) ?: continue
                    val name = row.optString(0)
                    val tier = row.optString(1)
                    val avg = row.optDouble(2, 4.30)
                    if (name.isNotBlank() && tier.isNotBlank()) {
                        list.add(Triple(name, tier, avg))
                    }
                }
                if (list.isNotEmpty()) {
                    AugmentCatalog.updateLiveTiers(list)
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        Toast.makeText(context, "Đã đồng bộ ${list.size} hạng Lõi từ MetaTFT!", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(
        context: Context,
        webView: WebView,
        progressBar: ProgressBar? = null
    ) {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.setBackgroundColor(Palette.bg)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgentString.replace("; wv", "")
        }

        webView.addJavascriptInterface(JsBridge(context.applicationContext), "AndroidBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar?.let {
                    it.progress = newProgress
                    it.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val host = request?.url?.host?.lowercase() ?: return null
                if (AD_HOSTS.any { host.contains(it) }) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progressBar?.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar?.visibility = View.GONE
                view?.evaluateJavascript(CLEAN_UI_JS, null)
            }
        }
    }
}

package io.github.achyuki.folddevtools.ui.component

import android.annotation.SuppressLint
import android.util.Log
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.achyuki.folddevtools.TAG
import io.github.achyuki.folddevtools.preferences

const val PREF_DEVTOOLS_SCALE = "devtools_scale"
const val PREF_HIDE_SCREENCAST = "hide_screencast"
const val DEFAULT_DEVTOOLS_SCALE = 85
const val MIN_DEVTOOLS_SCALE = 50
const val MAX_DEVTOOLS_SCALE = 150

class DevtoolsWebViewController(
    initialScale: Int = preferences.getInt(PREF_DEVTOOLS_SCALE, DEFAULT_DEVTOOLS_SCALE),
    initialHideScreencast: Boolean = preferences.getBoolean(PREF_HIDE_SCREENCAST, true)
) {
    internal var webView: WebView? = null
    var scalePercent by mutableIntStateOf(initialScale.coerceIn(MIN_DEVTOOLS_SCALE, MAX_DEVTOOLS_SCALE))
        private set
    var hideScreencast by mutableStateOf(initialHideScreencast)
        private set

    fun setScale(percent: Int) {
        val clamped = percent.coerceIn(MIN_DEVTOOLS_SCALE, MAX_DEVTOOLS_SCALE)
        scalePercent = clamped
        preferences.edit().putInt(PREF_DEVTOOLS_SCALE, clamped).apply()
        webView?.let { applyScaleToWebView(it, clamped) }
    }

    fun zoomIn() = setScale(scalePercent + 10)

    fun zoomOut() = setScale(scalePercent - 10)

    fun resetZoom() = setScale(100)

    fun toggleScreencastVisibility() {
        hideScreencast = !hideScreencast
        preferences.edit().putBoolean(PREF_HIDE_SCREENCAST, hideScreencast).apply()
        webView?.let { applyScreencastState(it, !hideScreencast) }
    }

    fun reload() {
        webView?.reload()
    }

    fun goBack(): Boolean {
        val wv = webView ?: return false
        return if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    internal fun presetScreencastStorage(view: WebView) {
        if (!hideScreencast) return
        view.evaluateJavascript(
            "try { localStorage.setItem('screencast-enabled', 'false'); } catch(e) {}",
            null
        )
    }

    internal fun applyScreencastState(view: WebView, enabled: Boolean) {
        val targetStr = if (enabled) "true" else "false"
        val js = """
            (function() {
                try { localStorage.setItem('screencast-enabled', '$targetStr'); } catch(e) {}
                function findScreencastBtn(root) {
                    if (!root) return null;
                    var btn = root.querySelector('button[aria-label="Toggle screencast"], [aria-label="Toggle screencast"]');
                    if (btn) return btn;
                    var all = root.querySelectorAll('*');
                    for (var i = 0; i < all.length; i++) {
                        if (all[i].shadowRoot) {
                            var found = findScreencastBtn(all[i].shadowRoot);
                            if (found) return found;
                        }
                    }
                    return null;
                }
                var btn = findScreencastBtn(document);
                if (btn) {
                    var isPressed = btn.getAttribute('aria-pressed') === 'true' || btn.classList.contains('toolbar-state-on') || btn.classList.contains('toggled');
                    if (isPressed !== $targetStr) {
                        btn.click();
                    }
                }
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    internal fun applyScaleToWebView(view: WebView, percent: Int) {
        val factor = percent / 100.0
        val js = """
            (function() {
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) {
                    meta = document.createElement('meta');
                    meta.name = 'viewport';
                    document.head.appendChild(meta);
                }
                meta.content = 'width=device-width, initial-scale=1.0, maximum-scale=3.0, user-scalable=yes';
                document.documentElement.style.zoom = '$factor';
                if (!document.getElementById('folddevtools-mobile-style')) {
                    var style = document.createElement('style');
                    style.id = 'folddevtools-mobile-style';
                    style.textContent = 'html, body { touch-action: manipulation; }';
                    document.head.appendChild(style);
                }
                window.dispatchEvent(new Event('resize'));
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }
}

@Composable
fun rememberDevtoolsWebViewController(): DevtoolsWebViewController {
    return remember {
        val saved = runCatching {
            preferences.getInt(PREF_DEVTOOLS_SCALE, DEFAULT_DEVTOOLS_SCALE)
        }.getOrElse {
            preferences.getString(PREF_DEVTOOLS_SCALE, null)?.toIntOrNull() ?: DEFAULT_DEVTOOLS_SCALE
        }
        DevtoolsWebViewController(saved)
    }
}

@Composable
fun DevtoolsFrontend(
    url: String,
    controller: DevtoolsWebViewController = rememberDevtoolsWebViewController(),
    onBack: (() -> Unit)? = null
) {
    Log.i(TAG, "loadweb $url")
    ComposeWebView(
        url = url,
        controller = controller,
        onBack = onBack,
        modifier = Modifier.fillMaxSize()
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ComposeWebView(
    url: String,
    controller: DevtoolsWebViewController = rememberDevtoolsWebViewController(),
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val latestOnBack by rememberUpdatedState(onBack)

    DisposableEffect(controller) {
        onDispose {
            controller.webView?.destroy()
            controller.webView = null
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, startedUrl, favicon)
                        if (view != null) {
                            controller.presetScreencastStorage(view)
                        }
                    }

                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        super.onPageFinished(view, loadedUrl)
                        if (view != null) {
                            controller.applyScaleToWebView(view, controller.scalePercent)
                            if (controller.hideScreencast) {
                                controller.applyScreencastState(view, false)
                                view.postDelayed({ controller.applyScreencastState(view, false) }, 600)
                                view.postDelayed({ controller.applyScreencastState(view, false) }, 1500)
                            }
                        }
                    }
                }
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    allowContentAccess = true
                    allowFileAccess = true
                    loadWithOverviewMode = false
                    useWideViewPort = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                }
                setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        if (canGoBack()) {
                            goBack()
                        } else if (latestOnBack != null) {
                            latestOnBack?.invoke()
                        } else {
                            activity?.onBackPressedDispatcher?.onBackPressed()
                        }
                        true
                    } else {
                        false
                    }
                }

                controller.webView = this
                loadUrl(url)
            }
        },
        modifier = modifier,
        update = { view ->
            controller.webView = view
        }
    )
}

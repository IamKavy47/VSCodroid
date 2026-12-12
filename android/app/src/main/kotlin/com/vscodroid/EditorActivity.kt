package com.vscodroid

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.vscodroid.chroot.ChrootServerService
import com.vscodroid.chroot.ChrootSettings
import com.vscodroid.chroot.PortProbe
import com.vscodroid.chroot.ServerState
import com.vscodroid.keyboard.BackObserverLayout
import com.vscodroid.keyboard.ExtraKeyRow
import com.vscodroid.keyboard.KeyInjector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The editor: a WebView showing the server that runs inside the chroot, with the extra
 * key row (Ctrl, Esc, Tab, arrows, brackets) under it for the soft keyboard.
 *
 * Leaving this screen does not stop the server. Press Back twice to leave, or use the
 * notification's Stop action to stop the server.
 */
class EditorActivity : AppCompatActivity() {

    private lateinit var settings: ChrootSettings
    private lateinit var webView: WebView
    private lateinit var extraKeyRow: ExtraKeyRow
    private var lastBackAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_editor)
        settings = ChrootSettings(this)

        webView = findViewById(R.id.webView)
        extraKeyRow = findViewById(R.id.extraKeyRow)
        val container = findViewById<BackObserverLayout>(R.id.webViewContainer)

        configureWebView()
        extraKeyRow.keyInjector = KeyInjector(webView)
        extraKeyRow.setupWithRootView(container)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastBackAt < BACK_WINDOW_MS) {
                        finish()
                    } else {
                        lastBackAt = now
                        Toast.makeText(this@EditorActivity, R.string.editor_back_hint, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )

        // Leave when the server is gone, rather than showing a dead page.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ChrootServerService.state.collect { state ->
                    when (state) {
                        is ServerState.Failed -> finish()
                        ServerState.Stopped -> {
                            // The state resets with the process; a server that outlived it is still fine.
                            val alive = withContext(Dispatchers.IO) { PortProbe.isOpen(settings.port) }
                            if (!alive) finish()
                        }
                        else -> Unit
                    }
                }
            }
        }

        webView.loadUrl(settings.editorUrl())
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = false
            allowFileAccess = false
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
        }

        // The editor cannot be typed into unless the WebView holds Android focus: without
        // it the keyboard never rises, or its input is discarded. A tap moves the caret
        // inside the page but does not move Android focus, so it is requested up front and
        // again on every touch-down. The listener returns false, so touches are untouched.
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        webView.requestFocus()
        webView.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !view.isFocused) view.requestFocus()
            false
        }

        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        webView.overScrollMode = WebView.OVER_SCROLL_NEVER
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.colorBackground))

        // A WebChromeClient must be set for JavaScript dialogs to show at all.
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (isEditorUri(uri) || uri.scheme == "about") return false
                openExternally(uri)
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // Installs the page-side half of the key row (held Ctrl, Alt and Shift).
                extraKeyRow.keyInjector?.setupModifierInterceptor()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) showLoadError(view, error.description?.toString())
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Toast.makeText(this@EditorActivity, R.string.editor_renderer_gone, Toast.LENGTH_LONG).show()
                finish()
                return true
            }
        }
    }

    private fun isEditorUri(uri: Uri): Boolean =
        uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == settings.port

    private fun openExternally(uri: Uri) {
        if (uri.scheme != "http" && uri.scheme != "https" && uri.scheme != "mailto") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.editor_no_app_for_link, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLoadError(view: WebView, description: String?) {
        val message = TextUtils.htmlEncode(getString(R.string.editor_load_error))
        val detail = TextUtils.htmlEncode(description ?: "")
        val html = "<html><body style=\"background:#1e1e1e;color:#cccccc;font-family:sans-serif;padding:24px\">" +
            "<h3>$message</h3><p>$detail</p></body></html>"
        view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        extraKeyRow.keyInjector = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val BACK_WINDOW_MS = 2000L
    }
}

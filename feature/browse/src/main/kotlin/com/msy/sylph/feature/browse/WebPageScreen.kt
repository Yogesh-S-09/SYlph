package com.msy.sylph.feature.browse

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import com.msy.sylph.core.designsystem.icon.SylphIcons
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A source's site in Sylph's own browser. Its cookies are the ones source requests send, and it
 * uses the same user agent: passing a site's bot check ("Just a moment…") or signing in here
 * lets the source in too. [headers]: those of the source the site belongs to, whose User-Agent
 * (NetMirror's, say) replaces [userAgent], as in Mihon's WebView.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPageScreen(url: String, title: String, userAgent: String, onBack: () -> Unit, headers: Map<String, String> = emptyMap()) {
    val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value?.takeIf { it.isNotBlank() } ?: userAgent
    val extra = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
    val context = LocalContext.current
    var pageTitle by remember { mutableStateOf(title) }
    var pageUrl by remember { mutableStateOf(url) }
    var progress by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) { view?.goBack() }
    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            view?.apply {
                stopLoading()
                destroy()
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Column {
                        Text(pageTitle.ifBlank { title }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            pageUrl.toHttpUrlOrNull()?.host ?: pageUrl,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.Close, contentDescription = "Close") } },
                actions = {
                    IconButton(onClick = { view?.reload() }) { Icon(SylphIcons.Refresh, contentDescription = "Reload") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Open in browser") },
                                leadingIcon = { Icon(SylphIcons.OpenInNew, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl)))
                                    } catch (e: ActivityNotFoundException) {
                                        Toast.makeText(context, "No browser to open it", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Clear this site's cookies") },
                                leadingIcon = { Icon(SylphIcons.Delete, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    clearCookies(pageUrl)
                                    view?.reload()
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = agent
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            // Web pages stay here; other links (mail, apps) go to their apps.
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val scheme = request.url.scheme?.lowercase()
                                if (scheme == "http" || scheme == "https") return false
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                pageUrl = url
                                canGoBack = view.canGoBack()
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                pageUrl = url
                                canGoBack = view.canGoBack()
                                CookieManager.getInstance().flush()
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView, title: String?) {
                                if (!title.isNullOrBlank()) pageTitle = title
                            }
                        }
                        loadUrl(url, extra)
                        view = this
                    }
                },
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            )
        }
    }
}

/** Expires every cookie the site set (a stale bot-check cookie can keep a source locked out). */
private fun clearCookies(url: String) {
    val manager = CookieManager.getInstance()
    val host = url.toHttpUrlOrNull()?.host ?: return
    val domains = buildList {
        val parts = host.split('.')
        for (i in 0 until parts.size - 1) add(parts.drop(i).joinToString("."))
    }
    for (domain in domains) {
        val cookies = manager.getCookie("https://$domain") ?: continue
        for (cookie in cookies.split(';')) {
            val name = cookie.substringBefore('=').trim()
            if (name.isEmpty()) continue
            for (d in listOf(domain, ".$domain")) {
                manager.setCookie("https://$domain", "$name=; Max-Age=0; Path=/; Domain=$d")
            }
            manager.setCookie("https://$domain", "$name=; Max-Age=0; Path=/")
        }
    }
    manager.flush()
}

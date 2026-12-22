package com.msy.sylph

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.msy.sylph.core.designsystem.theme.SylphTheme
import com.msy.sylph.ui.SylphApp
import com.msy.sylph.ui.splash.SylphSplash
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** A book opened from another app (see [OpenBookActivity]), until the app has shown it. */
    private val openRequest = MutableStateFlow<OpenBook?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again when the activity is recreated: the request was handled then.
        if (savedInstanceState == null) openRequest.value = OpenBookActivity.requested(intent)

        val store = (application as SylphApplication).appearanceStore

        setContent {
            val appearance by store.appearance.collectAsState()
            val dark = appearance.mode.isDark(isSystemInDarkTheme())

            // Status/navigation bar icons follow the in-app theme mode, not just the system's.
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            SylphTheme(appTheme = appearance.theme, themeMode = appearance.mode, amoled = appearance.amoled) {
                // Branded splash only on a cold start, not on rotation / process restore, nor
                // when a book is being opened from another app.
                var showSplash by rememberSaveable { mutableStateOf(savedInstanceState == null && openRequest.value == null) }
                Box {
                    SylphApp(
                        appearance = appearance,
                        store = store,
                        onReplaySplash = { showSplash = true },
                        openRequest = openRequest,
                        onOpenHandled = { openRequest.value = null },
                    )
                    AnimatedVisibility(visible = showSplash, exit = fadeOut(tween(300))) {
                        SylphSplash(onFinished = { showSplash = false })
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Cookies (Cloudflare checks passed, sign-ins) reach the disk before the system may end Sylph.
        runCatching { android.webkit.CookieManager.getInstance().flush() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        OpenBookActivity.requested(intent)?.let { openRequest.value = it }
    }
}

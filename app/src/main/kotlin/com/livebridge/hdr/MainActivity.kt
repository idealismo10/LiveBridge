package com.livebridge.hdr

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.livebridge.hdr.data.ShareInbox
import com.livebridge.hdr.platform.ShareDebug
import com.livebridge.hdr.ui.nav.AppNavHost
import com.livebridge.hdr.ui.theme.LiveBridgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ShareDebug.write(
            this,
            "MainActivity onCreate saved=${savedInstanceState != null} action=${intent?.action} " +
                "type=${intent?.type} clip=${intent?.clipData?.itemCount}",
        )
        if (savedInstanceState == null) submitShare(intent)
        setContent {
            LiveBridgeTheme {
                AppNavHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ShareDebug.write(this, "MainActivity onNewIntent action=${intent.action} type=${intent.type}")
        submitShare(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        ShareDebug.write(this, "MainActivity onWindowFocusChanged=$hasFocus")
    }

    private fun submitShare(intent: Intent?) {
        val uris = extractShareUris(intent)
        ShareDebug.write(
            this,
            "submitShare action=${intent?.action} type=${intent?.type} uris=${uris.size} " +
                uris.joinToString(",") { it.toString() },
        )
        if (uris.isNotEmpty()) ShareInbox.submit(uris)
    }

    private fun extractShareUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) {
            return emptyList()
        }
        val out = ArrayList<Uri>()
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { out.add(it) }
            }
        }
        if (out.isEmpty()) {
            if (intent.action == Intent.ACTION_SEND) {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) out.add(uri)
            } else {
                val uris: List<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (uris != null) out.addAll(uris)
            }
        }
        return out.distinct()
    }
}

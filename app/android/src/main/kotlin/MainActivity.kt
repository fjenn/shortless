package tech.opena.sanscroll.android

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import tech.opena.sanscroll.AndroidApp

/** The whole app is the shared code. This puts it in a window. */
class MainActivity : ComponentActivity() {
    private val app by lazy { AndroidApp.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        app.create(this, firstStart = savedInstanceState == null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        app.asked(intent)
    }

    override fun onPause() {
        super.onPause()
        app.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        app.destroy(this)
    }
}

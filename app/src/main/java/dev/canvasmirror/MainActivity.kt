package dev.canvasmirror

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.canvasmirror.ui.App

class MainActivity : ComponentActivity() {
    private val model: MirrorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent { App(model, onImmersive = ::showImmersive, onWideGamut = ::showWideGamut) }
    }

    override fun onStart() {
        super.onStart()
        model.resume()
        model.search()
    }

    override fun onStop() {
        model.pause()
        super.onStop()
    }

    private fun showImmersive(on: Boolean) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
    }

    /** Wide gamut costs memory and power, so it is on only while the canvas needs it. */
    private fun showWideGamut(on: Boolean) {
        window.colorMode = if (on && resources.configuration.isScreenWideColorGamut) {
            ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
        } else {
            ActivityInfo.COLOR_MODE_DEFAULT
        }
    }
}

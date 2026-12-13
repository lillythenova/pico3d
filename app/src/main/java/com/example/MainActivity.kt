package com.example

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.ui.SandboxScreen
import com.example.ui.theme.Pico3DTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            Pico3DTheme {
                SandboxScreen()
            }
        }
    }

    /**
     * Unlocks 90Hz / 120Hz / 144Hz display modes on high-refresh-rate phones while
     * Idle Sleep still drops GPU rendering strictly to 0 FPS when spheres rest.
     */
    @Suppress("DEPRECATION")
    private fun requestHighestRefreshRate() {
        try {
            val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                windowManager.defaultDisplay
            } ?: return
            val bestMode = currentDisplay.supportedModes.maxByOrNull { it.refreshRate } ?: return
            if (bestMode.refreshRate > 60.5f) {
                val lp = window.attributes
                lp.preferredDisplayModeId = bestMode.modeId
                window.attributes = lp
            }
        } catch (_: Throwable) {
            // Gracefully stay on default refresh rate
        }
    }
}

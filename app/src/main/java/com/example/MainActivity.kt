package com.example

import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.example.engine.Pico3DSurfaceView
import com.example.engine.TextureManager
import com.example.ui.SandboxScreen
import com.example.ui.theme.Pico3DTheme

class MainActivity : ComponentActivity() {

    private var glSurfaceView: Pico3DSurfaceView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Decompress pre-baked PBR + silk textures in parallel before EGL or Compose start (~3ms).
        TextureManager.prewarmAsync(applicationContext)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        // Mount pure-Java OpenGL ES 2.0 SurfaceView natively first so Frame 1 renders immediately
        // without loading or blocking on Jetpack Compose / Material3 / FreeType during onCreate().
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0B0828.toInt())
        }
        val surfaceView = Pico3DSurfaceView(this)
        glSurfaceView = surfaceView
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        // Mount lightweight Compose HUD overlay right after first window traversal starts EGL Frame 1.
        root.post {
            if (!isFinishing && !isDestroyed) {
                val hudView = ComposeView(this).apply {
                    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                    setContent {
                        Pico3DTheme {
                            SandboxScreen(externalSurfaceView = surfaceView)
                        }
                    }
                }
                root.addView(
                    hudView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView?.resumeEngine()
    }

    override fun onPause() {
        glSurfaceView?.pauseEngine()
        super.onPause()
    }
}

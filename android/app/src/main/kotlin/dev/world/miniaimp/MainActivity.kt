package dev.world.miniaimp

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.world.miniaimp.ui.MiniAimpApp
import dev.world.miniaimp.ui.theme.MiniAIMPTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.parseColor("#080808")),
            navigationBarStyle = SystemBarStyle.dark(Color.parseColor("#080808")),
        )
        setContent {
            MiniAIMPTheme {
                MiniAimpApp()
            }
        }
    }
}

package studio.arite.lunaris

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import studio.arite.lunaris.display.DisplayActivity
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.programs.Programs
import studio.arite.lunaris.runtime.WineRuntime
import studio.arite.lunaris.ui.home.HomeScreen
import studio.arite.lunaris.ui.theme.LunarisTheme
import studio.arite.lunaris.ui.theme.Sky

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        Programs.load(this)
        setContent {
            LunarisTheme {
                HomeScreen(
                    sky = Sky.Midnight,
                    onLaunch = { program, _ -> launch(program) },
                    onAdd = {},
                    onSettings = {},
                    onProgramSettings = {},
                )
            }
        }
    }

    private fun launch(program: Program) {
        startActivity(Intent(this, DisplayActivity::class.java))
        WineRuntime.launch(this, listOf(program.exe))
    }
}

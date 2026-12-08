package dev.verdant.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.verdant.core.settings.ThemeSetting
import dev.verdant.launcher.game.GameActivity
import dev.verdant.launcher.shell.CrashRoute
import dev.verdant.launcher.shell.MainViewModel
import dev.verdant.launcher.shell.VerdantNavHost
import dev.verdant.ui.components.BackgroundImage
import dev.verdant.ui.theme.Accent
import dev.verdant.ui.theme.ThemeMode
import dev.verdant.ui.theme.VerdantTheme
import dev.verdant.ui.util.AppLocale

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    /** Set when the game process ended with an error and handed us its exit code. */
    private val crash = mutableStateOf<CrashRoute?>(null)
    /** Instance a home-screen shortcut asked to start. */
    private val shortcut = mutableStateOf<String?>(null)
    /** Skin the skin-of-the-day widget asked to open. */
    private val skin = mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) { readExit(intent); readShortcut(intent) }
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val mode = when (settings?.theme ?: ThemeSetting.DARK) {
                ThemeSetting.SYSTEM -> ThemeMode.SYSTEM
                ThemeSetting.DARK -> ThemeMode.DARK
                ThemeSetting.LIGHT -> ThemeMode.LIGHT
            }
            val fullscreen = settings?.launcherFullscreen == true
            LaunchedEffect(fullscreen) {
                WindowCompat.getInsetsController(window, window.decorView).run {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    if (fullscreen) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
                }
            }
            VerdantTheme(mode, dynamicColor = settings?.dynamicColor == true, accent = Accent.of(settings?.accent)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    settings?.backgroundImage?.let { BackgroundImage(it, settings?.backgroundOpacity ?: 35, settings?.backgroundBlur ?: 0) }
                    VerdantNavHost(vm, crash.value, onCrashShown = { crash.value = null }, shortcut = shortcut.value, onShortcutHandled = { shortcut.value = null }, skin = skin.value, onSkinHandled = { skin.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readExit(intent)
        readShortcut(intent)
    }

    override fun onStop() {
        super.onStop()
        // Widgets pick up pins, renames and new skins made in the app.
        lifecycleScope.launch { dev.verdant.feature.widgets.HomeWidgets.updateAll(applicationContext) }
    }

    override fun onResume() {
        super.onResume()
        vm.launcher.refreshRunning()
    }

    private fun readShortcut(intent: Intent) {
        dev.verdant.feature.widgets.HomeWidgets.skinFrom(intent)?.let { id -> intent.action = Intent.ACTION_MAIN; skin.value = id; return }
        val id = dev.verdant.ui.util.InstanceShortcuts.instanceFrom(intent) ?: return
        intent.action = Intent.ACTION_MAIN
        shortcut.value = id
    }

    private fun readExit(intent: Intent) {
        if (!intent.hasExtra(GameActivity.EXTRA_EXIT_CODE)) return
        val code = intent.getIntExtra(GameActivity.EXTRA_EXIT_CODE, 0)
        val signal = intent.getBooleanExtra(GameActivity.EXTRA_EXIT_SIGNAL, false)
        intent.removeExtra(GameActivity.EXTRA_EXIT_CODE)
        vm.launcher.refreshRunning()
        if (code != 0 || signal) crash.value = CrashRoute(code, signal, intent.getStringExtra(GameActivity.EXTRA_GAME_DIR), intent.getStringExtra(GameActivity.EXTRA_INSTANCE_ID))
    }
}

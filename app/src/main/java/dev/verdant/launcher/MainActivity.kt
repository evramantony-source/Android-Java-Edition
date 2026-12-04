package dev.verdant.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import dagger.hilt.android.AndroidEntryPoint
import dev.verdant.launcher.debug.DebugLaunchScreen
import dev.verdant.launcher.game.GameActivity
import dev.verdant.launcher.util.LogShare
import dev.verdant.ui.theme.VerdantTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** Set when the game process ended with an error and handed us its exit code. */
    private val gameExit = mutableStateOf<GameExit?>(null)

    data class GameExit(val code: Int, val signal: Boolean, val gameDir: String?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readExit(intent)
        setContent {
            VerdantTheme {
                DebugLaunchScreen()
                gameExit.value?.let { exit ->
                    AlertDialog(
                        onDismissRequest = { gameExit.value = null },
                        title = { Text(stringResource(R.string.game_crashed_title)) },
                        text = {
                            Text(
                                if (exit.signal) stringResource(R.string.game_crashed_signal, exit.code)
                                else stringResource(R.string.game_crashed_code, exit.code)
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { exit.gameDir?.let { LogShare.share(this, java.io.File(it)) }; gameExit.value = null }) {
                                Text(stringResource(R.string.share_log))
                            }
                        },
                        dismissButton = { TextButton(onClick = { gameExit.value = null }) { Text(stringResource(R.string.close)) } },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readExit(intent)
    }

    private fun readExit(intent: Intent) {
        if (!intent.hasExtra(GameActivity.EXTRA_EXIT_CODE)) return
        val code = intent.getIntExtra(GameActivity.EXTRA_EXIT_CODE, 0)
        val signal = intent.getBooleanExtra(GameActivity.EXTRA_EXIT_SIGNAL, false)
        intent.removeExtra(GameActivity.EXTRA_EXIT_CODE)
        if (code != 0 || signal) gameExit.value = GameExit(code, signal, intent.getStringExtra(GameActivity.EXTRA_GAME_DIR))
    }
}

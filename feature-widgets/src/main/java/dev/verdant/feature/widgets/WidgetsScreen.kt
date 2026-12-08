package dev.verdant.feature.widgets

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard

/** Lists the home-screen widgets with a button to add each one. */
@Composable
fun WidgetsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val unsupported = stringResource(R.string.widgets_pin_unsupported)
    // Opening this page redraws placed widgets, so a feature toggle shows at once.
    LaunchedEffect(Unit) { HomeWidgets.updateAll(context) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.widgets_title), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.widgets_body), style = MaterialTheme.typography.bodyMedium)
            listOf(
                Triple(ContinueReceiver::class.java, R.string.widgets_continue, R.string.widgets_continue_desc),
                Triple(FavoritesReceiver::class.java, R.string.widgets_favorites, R.string.widgets_favorites_desc),
                Triple(SkinReceiver::class.java, R.string.widgets_skin, R.string.widgets_skin_desc),
            ).forEach { (receiver, title, desc) ->
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(desc), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton({
                            if (!HomeWidgets.requestPin(context, receiver)) Toast.makeText(context, unsupported, Toast.LENGTH_LONG).show()
                        }) { Text(stringResource(R.string.widgets_add)) }
                    }
                }
            }
        }
    }
}

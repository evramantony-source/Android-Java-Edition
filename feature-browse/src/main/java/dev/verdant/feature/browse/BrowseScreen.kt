package dev.verdant.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons

/** Browse Modrinth/CurseForge. Implemented in Phase 4 (loaders and content). */
@Composable
fun BrowseScreen() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    EmptyState(Icons.Browse, stringResource(R.string.browse_soon), stringResource(R.string.browse_soon_body))
}

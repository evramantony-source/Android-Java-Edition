package dev.verdant.feature.controls

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.verdant.controls.LayoutStore
import dev.verdant.core.paths.LauncherPaths
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ControlsModule {
    @Provides
    @Singleton
    fun layoutStore(paths: LauncherPaths, @ApplicationContext context: Context): LayoutStore = LayoutStore(paths.controlLayouts, { context.assets.open(LayoutStore.UPSTREAM_ASSET) }) { context.assets.open(LayoutStore.ASSET) }
}

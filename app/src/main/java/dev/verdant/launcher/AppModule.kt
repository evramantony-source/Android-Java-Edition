package dev.verdant.launcher

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.engine.ZalithEngine
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun paths(@ApplicationContext ctx: Context): LauncherPaths = LauncherPaths.default(ctx)

    @Provides @Singleton
    fun engine(@ApplicationContext ctx: Context): ZalithEngine =
        ZalithEngine(ctx, BuildConfig.APP_NAME, BuildConfig.VERSION_NAME)
}

package dev.verdant.launcher

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.verdant.engine.ZalithEngine
import dev.verdant.engine.api.LaunchEngine
import dev.verdant.engine.api.RuntimeManager
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun engine(@ApplicationContext ctx: Context, paths: dev.verdant.core.paths.LauncherPaths, compat: dev.verdant.core.compat.CompatStore): ZalithEngine {
        dev.verdant.engine.versions.GameVersions.gameHome = paths.gameHome
        return ZalithEngine(ctx, BuildConfig.APP_NAME, BuildConfig.VERSION_NAME).also { it.compatProvider = { compat.current() } }
    }

    @Provides fun launchEngine(e: ZalithEngine): LaunchEngine = e
    @Provides fun runtimeManager(e: ZalithEngine): RuntimeManager = e
    @Provides fun rendererCatalog(e: ZalithEngine): dev.verdant.engine.api.RendererCatalog = e

    @Provides @Singleton
    fun javaRunner(@ApplicationContext ctx: Context): dev.verdant.core.install.loader.JavaRunner = dev.verdant.engine.jvm.ZalithJavaRunner(ctx)

    @Provides fun launchController(c: dev.verdant.launcher.launch.LaunchCoordinator): dev.verdant.core.launch.LaunchController = c

    /** Azure application (client) ID from the MS_CLIENT_ID CI secret; empty disables Microsoft sign-in. */
    @Provides @Named("msClientId") fun msClientId(): String = BuildConfig.MS_CLIENT_ID

    /** CurseForge API key from the CURSEFORGE_API_KEY CI secret; empty hides CurseForge in Browse. */
    @Provides @Named("curseforgeKey") fun curseforgeKey(): String = BuildConfig.CURSEFORGE_API_KEY
}

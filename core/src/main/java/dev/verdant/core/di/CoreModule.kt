package dev.verdant.core.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.verdant.core.auth.MicrosoftAuth
import dev.verdant.core.auth.YggdrasilAuth
import dev.verdant.core.data.AccountDao
import dev.verdant.core.data.AuthServerDao
import dev.verdant.core.data.VerdantDatabase
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.install.VersionCatalog
import dev.verdant.core.install.loader.FabricLikeProvider
import dev.verdant.core.install.loader.ForgeLikeProvider
import dev.verdant.core.install.loader.LoaderProvider
import dev.verdant.core.model.LoaderType
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.security.KeystoreCipher
import dev.verdant.core.security.SecretCipher
import dev.verdant.core.settings.LauncherSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import javax.inject.Named
import javax.inject.Singleton

/** Core singletons. The app module supplies `@Named("msClientId")`. */
@Module
@InstallIn(SingletonComponent::class)
object CoreModule {
    @Provides @Singleton
    fun dataStore(@ApplicationContext ctx: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(produceFile = { ctx.preferencesDataStoreFile("launcher") })

    @Provides @Singleton
    fun paths(@ApplicationContext ctx: Context, settings: dev.verdant.core.settings.SettingsRepository): LauncherPaths {
        // Read once at start-up; changing the storage location takes effect after a restart.
        val root = runBlocking { runCatching { settings.settings.first().storageRoot }.getOrNull() }
        return LauncherPaths.forRoot(ctx, root)
    }

    @Provides @Singleton
    fun compatStore(@ApplicationContext ctx: Context, paths: LauncherPaths): dev.verdant.core.compat.CompatStore =
        dev.verdant.core.compat.CompatStore(java.io.File(paths.root, "compat/overrides.json")) {
            runCatching { ctx.assets.open("compat/overrides.json") }.getOrNull()
        }

    @Provides @Singleton
    fun launcherLog(paths: LauncherPaths): dev.verdant.core.log.LauncherLog = dev.verdant.core.log.LauncherLog(paths.launcherLogs)

    @Provides @Singleton
    fun database(@ApplicationContext ctx: Context): VerdantDatabase =
        Room.databaseBuilder(ctx, VerdantDatabase::class.java, "verdant.db").build()

    @Provides fun accountDao(db: VerdantDatabase): AccountDao = db.accounts()
    @Provides fun authServerDao(db: VerdantDatabase): AuthServerDao = db.authServers()

    @Provides @Singleton fun cipher(): SecretCipher = KeystoreCipher()

    @Provides @Singleton
    fun microsoftAuth(@Named("msClientId") clientId: String): MicrosoftAuth = MicrosoftAuth(clientId)

    @Provides @Singleton fun yggdrasil(): YggdrasilAuth = YggdrasilAuth()

    @Provides @Singleton
    fun installer(paths: LauncherPaths, @ApplicationContext ctx: Context): VanillaInstaller {
        val unlisted by lazy { VersionCatalog.parseUnlisted(assetOrNull(ctx, "game/unlist_versions.json")) }
        return VanillaInstaller(paths, LauncherSettings().concurrentDownloads) { unlisted }
    }

    @Provides @Singleton
    fun optiFine(paths: LauncherPaths, installer: VanillaInstaller, runner: dev.verdant.core.install.loader.JavaRunner) =
        dev.verdant.core.install.loader.OptiFineProvider(paths, installer, runner)

    @Provides @Singleton
    fun gameInstaller(
        paths: LauncherPaths, installer: VanillaInstaller, instances: dev.verdant.core.repo.InstanceRepository,
        runner: dev.verdant.core.install.loader.JavaRunner, optiFine: dev.verdant.core.install.loader.OptiFineProvider,
        compat: dev.verdant.core.compat.CompatStore,
    ): dev.verdant.core.install.GameInstaller {
        val providers = buildMap<LoaderType, LoaderProvider> {
            listOf(LoaderType.FABRIC, LoaderType.QUILT, LoaderType.LEGACY_FABRIC).forEach { put(it, FabricLikeProvider(it, paths)) }
            listOf(LoaderType.FORGE, LoaderType.NEOFORGE).forEach { put(it, ForgeLikeProvider(it, paths, installer, runner)) }
            put(LoaderType.OPTIFINE, optiFine)
        }
        return dev.verdant.core.install.GameInstaller(paths, installer, instances, providers) { compat.current() }
    }

    @Provides @Singleton
    fun curseForgeKeys(@ApplicationContext ctx: Context) = dev.verdant.core.content.CurseForgeKeyStore(
        // Private to the app and outside everything that is shared, exported or backed up (D-122).
        java.io.File(ctx.noBackupFilesDir, "curseforge.key"), KeystoreCipher("verdant_curseforge_key"),
    )

    @Provides @Singleton
    fun curseForge() = dev.verdant.core.content.CurseForgeSource()

    @Provides @Singleton
    fun contentSources(keys: dev.verdant.core.content.CurseForgeKeyStore, curseForge: dev.verdant.core.content.CurseForgeSource): dev.verdant.core.content.ContentSources =
        dev.verdant.core.content.ContentSources(dev.verdant.core.content.ModrinthSource(), curseForge) { keys.hasKey.value }

    @Provides @Singleton
    fun contentInstaller(sources: dev.verdant.core.content.ContentSources) = dev.verdant.core.content.ContentInstaller(sources)

    @Provides @Singleton
    fun updateChecker(sources: dev.verdant.core.content.ContentSources) = dev.verdant.core.content.UpdateChecker(sources)

    @Provides @Singleton
    fun packFiles(sources: dev.verdant.core.content.ContentSources) = dev.verdant.core.content.modpack.PackFiles(sources)

    @Provides @Singleton
    fun modpackInstaller(
        paths: LauncherPaths, instances: dev.verdant.core.repo.InstanceRepository,
        sources: dev.verdant.core.content.ContentSources, games: dev.verdant.core.install.GameInstaller,
        packFiles: dev.verdant.core.content.modpack.PackFiles,
    ) = dev.verdant.core.content.modpack.ModpackInstaller(paths, instances, sources, games, packFiles)

    @Provides @Singleton
    fun controlSettings(paths: LauncherPaths) = dev.verdant.core.settings.ControlSettingsStore(paths.controls)

    @Provides @Singleton
    fun favorites(paths: LauncherPaths) = dev.verdant.core.content.FavoritesStore(java.io.File(paths.root, "favorites.json"))

    @Provides @Singleton
    fun catalog(installer: VanillaInstaller, @ApplicationContext ctx: Context): VersionCatalog =
        VersionCatalog(installer, { assetOrNull(ctx, "game/unlist_versions.json") }, { assetOrNull(ctx, "game/version-alias.csv") })

    private fun assetOrNull(ctx: Context, path: String) = runCatching { ctx.assets.open(path) }.getOrNull()
}

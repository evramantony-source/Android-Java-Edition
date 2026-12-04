package dev.verdant.core.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.verdant.core.net.DownloadSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After fun tearDown() = scope.cancel()

    private fun store(name: String = "s") = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "$name.preferences_pb") }

    @Test fun defaultsWhenEmpty() = runBlocking {
        val s = SettingsRepository(store()).current()
        assertEquals(LauncherSettings(), s)
        assertNull(s.defaultAccountId)
    }

    @Test fun updatePersists() = runBlocking {
        val store = store()
        val repo = SettingsRepository(store)
        repo.update { it.copy(defaultAccountId = "offline-x", downloadSource = DownloadSource.OFFICIAL_THEN_BMCLAPI, game = it.game.copy(ramMb = 4096)) }
        val again = SettingsRepository(store).current()
        assertEquals("offline-x", again.defaultAccountId)
        assertEquals(DownloadSource.OFFICIAL_THEN_BMCLAPI, again.downloadSource)
        assertEquals(4096, again.game.ramMb)
    }

    @Test fun corruptValueFallsBackToDefaults() = runBlocking {
        val store = store()
        store.edit { it[stringPreferencesKey("launcher_settings_v1")] = "{broken" }
        assertEquals(LauncherSettings(), SettingsRepository(store).current())
    }

    @Test fun unknownFieldsAreIgnored() = runBlocking {
        val store = store()
        store.edit { it[stringPreferencesKey("launcher_settings_v1")] = """{"futureSetting":1,"concurrentDownloads":8}""" }
        assertEquals(8, SettingsRepository(store).current().concurrentDownloads)
    }
}

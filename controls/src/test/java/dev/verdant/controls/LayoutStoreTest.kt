package dev.verdant.controls

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LayoutStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val upstream = File("../third_party/zalith/ZalithLauncher/src/main/assets/default_layout.json")
    private val verdant = File("src/main/assets/controls/verdant_default.json")
    private lateinit var store: LayoutStore
    private lateinit var dir: File

    @Before fun setUp() {
        assertTrue("submodule checkout needed", upstream.isFile)
        dir = tmp.newFolder("layouts")
        store = LayoutStore(dir, { upstream.inputStream() }) { verdant.inputStream() }
    }

    @Test fun defaultLayoutIsInstalledAndReadable() {
        val list = store.list()
        assertEquals(LayoutStore.DEFAULT, list.first().fileName)
        assertEquals(null, list.first().problem)
        val (name, layout) = store.load("")
        assertEquals(LayoutStore.DEFAULT, name)
        assertTrue(layout.layers.isNotEmpty())
    }

    @Test fun importsAZalithLayoutUnderAFreeName() {
        val text = upstream.readText()
        val a = store.import(text, "mine.json")
        val b = store.import(text, "mine.json")
        assertTrue(a != b)
        assertTrue(File(dir, a).isFile && File(dir, b).isFile)
        assertEquals(a, store.load(a).first)
    }

    @Test fun rejectsFilesThatAreNotLayouts() {
        try { store.import("{\"hello\":1}", "x.json"); fail() } catch (e: LayoutException) { assertTrue(e.message!!.isNotBlank()) }
        try { store.import("not json", "x.json"); fail() } catch (e: LayoutException) { assertTrue(e.message!!.isNotBlank()) }
    }

    @Test fun rejectsLayoutsFromANewerEditor() {
        val newer = upstream.readText().replace(Regex("\"editorVersion\"\\s*:\\s*\\d+"), "\"editorVersion\": 9999")
        try { store.import(newer, "x.json"); fail() } catch (e: LayoutException) { assertTrue(e.message!!.contains("newer")) }
    }

    @Test fun brokenLayoutFallsBackToDefault() {
        File(dir, "broken.json").writeText("{")
        assertEquals(LayoutStore.DEFAULT, store.load("broken.json").first)
        assertTrue(store.list().first { it.fileName == "broken.json" }.problem != null)
    }

    @Test fun createDuplicateDelete() = runTest {
        val name = store.create("My Layout!", "Layer 1")
        assertEquals("My_Layout.json", name)
        val copy = store.duplicate(name)
        assertTrue(store.exists(copy))
        store.delete(name)
        assertFalse(store.exists(name))
        // Deleting the default puts upstream's copy back.
        store.delete(LayoutStore.DEFAULT)
        assertTrue(store.exists(LayoutStore.DEFAULT))
    }

    @Test fun untouchedZalithDefaultIsReplacedAndKept() {
        upstream.copyTo(File(dir, LayoutStore.DEFAULT))
        val list = store.list()
        assertTrue(File(dir, LayoutStore.DEFAULT).readBytes().contentEquals(verdant.readBytes()))
        val kept = list.first { it.fileName.startsWith("zalith-default") }
        assertEquals("Zalith default", kept.name)
        assertTrue(File(dir, kept.fileName).readBytes().contentEquals(upstream.readBytes()))
    }

    @Test fun editedDefaultIsLeftAlone() {
        val edited = upstream.readText().replace("\"Esc\"", "\"Escape\"")
        File(dir, LayoutStore.DEFAULT).writeText(edited)
        store.list()
        assertEquals(edited, File(dir, LayoutStore.DEFAULT).readText())
        assertFalse(dir.list()!!.any { it.startsWith("zalith-default") })
    }

    @Test fun safeNames() {
        assertEquals("My_Layout", LayoutStore.safeBase("My Layout!"))
        assertEquals("evil", LayoutStore.safeBase("../../evil"))
        assertEquals("layout", LayoutStore.safeBase("///"))
        assertEquals(48, LayoutStore.safeBase("x".repeat(100)).length)
    }
}

package dev.verdant.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class LauncherLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun writesLinesAndStackTraces() {
        val log = LauncherLog(File(tmp.root, "logs"))
        assertTrue(log.open())
        log.write('I', "Test", "hello")
        log.write('E', "Test", "boom", IllegalStateException("bad"))
        log.close()
        val text = log.file!!.readText()
        assertTrue(text.contains("I/Test: hello"))
        assertTrue(text.contains("E/Test: boom"))
        assertTrue(text.contains("IllegalStateException: bad"))
    }

    @Test fun pruneKeepsRecentAndCurrent() {
        val dir = tmp.newFolder("logs")
        val now = System.currentTimeMillis()
        val old = File(dir, "launcher-2020-01-01_00-00-00.log").apply { writeText("x"); setLastModified(now - TimeUnit.DAYS.toMillis(10)) }
        val recent = File(dir, "launcher-2020-01-02_00-00-00.log").apply { writeText("x"); setLastModified(now - TimeUnit.DAYS.toMillis(2)) }
        val other = File(dir, "notes.txt").apply { writeText("x"); setLastModified(now - TimeUnit.DAYS.toMillis(30)) }
        val log = LauncherLog(dir)
        log.open(now)
        log.file!!.setLastModified(now - TimeUnit.DAYS.toMillis(30))
        assertEquals(1, log.prune(7, now))
        assertFalse(old.exists())
        assertTrue(recent.exists())
        assertTrue(other.exists())
        assertTrue(log.file!!.exists())
        assertEquals(2, log.files().size)
    }
}

package dev.verdant.ui.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstanceShortcutsTest {
    @Test fun acceptsInstanceFolderNames() {
        listOf("survival", "fabric-1.20.1", "pack_2", "a.b").forEach { assertTrue(it, InstanceShortcuts.validId(it)) }
    }

    @Test fun refusesPathsAndOddNames() {
        listOf("", "..", ".hidden", "../x", "a/b", "a\\b", "x".repeat(81), "naïve", "a b").forEach { assertFalse(it, InstanceShortcuts.validId(it)) }
    }
}

package dev.verdant.engine.launch

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ExtraJvmArgsTest {
    @Test fun missingAgentJarIsDropped() {
        val out = ExtraJvmArgs.checked(listOf("-javaagent:/x/ok.jar=/data/bridge", "-javaagent:/x/missing.jar", "-Dfoo=1", "notanoption"), exists = { it.name == "ok.jar" })
        assertEquals(listOf("-javaagent:/x/ok.jar=/data/bridge", "-Dfoo=1"), out)
    }

    @Test fun agentArgumentAfterEqualsIsNotPartOfThePath() {
        var seen: File? = null
        ExtraJvmArgs.checked(listOf("-javaagent:/x/a.jar=/a=b"), exists = { seen = it; true })
        assertEquals(File("/x/a.jar"), seen)
    }
}

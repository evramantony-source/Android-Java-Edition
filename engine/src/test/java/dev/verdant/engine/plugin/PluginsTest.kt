package dev.verdant.engine.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PluginsTest {
    @Test fun v1EnvSplitsRendererIdDlopenAndMesaPaths() {
        val (env, dlopen, id) = Plugins.parseV1Env("POJAV_RENDERER=opengles3_ng:DLOPEN=liba.so,libb.so:LIB_MESA_NAME=libmesa.so:LIBGL_ES=3", "/plug", "fallback")
        assertEquals("opengles3_ng", id)
        assertEquals(listOf("liba.so", "libb.so"), dlopen)
        assertEquals("/plug/libmesa.so", env["LIB_MESA_NAME"])
        assertEquals("3", env["LIBGL_ES"])
        assertTrue("POJAV_RENDERER" !in env)
    }

    @Test fun v2ConfigUsesDefaultsAndResolvesPluginPaths() {
        val json = """
            {"displayName":"Test GL","rendererId":"opengles3_test","rendererGLPath":"**|libtest.so","rendererEGLPath":"**|libtestegl.so",
             "dlopenLibPaths":["**|libdep.so"],"futureField":42,
             "env":[{"type":"NormalEnv","key":"A","value":"1"},
                    {"type":"ToggleableEnv","key":"B","value":"on","toggle":false},
                    {"type":"SelectableEnv","key":"C","items":{"defaultValue":"x","values":["x","y"]}},
                    {"type":"CustomizableEnv","key":"D","defaultValue":"d"}],
             "minMCVer":"1.17"}
        """.trimIndent()
        val r = Plugins.parseV2(json, "com.example.plugin", "/plug", "Example")
        assertEquals("opengles3_test", r.id)
        assertEquals("com.example.plugin", r.uniqueId)
        assertEquals("/plug/libtest.so", r.library)
        assertEquals("/plug/libtestegl.so", r.egl)
        assertEquals(listOf("/plug/libdep.so"), r.dlopen)
        assertEquals(mapOf("A" to "1", "C" to "x", "D" to "d"), r.env())
        assertEquals("1.17", r.minMc)
        assertTrue(r.mesaBased)
    }

    @Test fun nativeEntryStaysInsidePluginFolder() {
        val dir = Files.createTempDirectory("plug").toFile()
        val base = dir.canonicalPath
        assertEquals("K=$base/sub", Plugins.parseNativeEntry("K={nativeLibraryDir}/sub", dir.path))
        assertEquals("K=$base", Plugins.parseNativeEntry("K={nativeLibraryDir}/../../etc", dir.path))
        assertEquals("K=$base", Plugins.parseNativeEntry("K={nativeLibraryDir}", dir.path))
        assertEquals("-Dfoo=bar", Plugins.parseNativeEntry("-Dfoo=bar", dir.path))
        dir.deleteRecursively()
    }
}

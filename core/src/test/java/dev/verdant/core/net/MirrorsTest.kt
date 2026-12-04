package dev.verdant.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorsTest {
    private val jar = "https://piston-data.mojang.com/v1/objects/abc/client.jar"

    @Test fun officialOnlyByDefault() {
        val urls = Mirrors.urlsFor(jar, DownloadSource.OFFICIAL)
        assertEquals(listOf(jar, "https://launcher.mojang.com/v1/objects/abc/client.jar"), urls)
        assertTrue(urls.all { it.contains(".mojang.com/") })
    }

    @Test fun mirrorIsOptIn() {
        assertEquals(jar, Mirrors.urlsFor(jar, DownloadSource.OFFICIAL_THEN_BMCLAPI).first())
        assertTrue(Mirrors.urlsFor(jar, DownloadSource.BMCLAPI_THEN_OFFICIAL).first().startsWith("https://bmclapi2.bangbang93.com/"))
    }

    @Test fun unknownHostsPassThrough() {
        val u = "https://example.org/file"
        assertEquals(listOf(u), Mirrors.urlsFor(u, DownloadSource.OFFICIAL_THEN_BMCLAPI))
    }
}

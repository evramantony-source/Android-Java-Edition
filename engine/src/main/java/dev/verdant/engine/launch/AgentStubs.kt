package dev.verdant.engine.launch

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Classes from MioLibPatcher (a -javaagent) that its patches make game libraries call.
 *
 * MioLibPatcher rewrites OSHI's `oshi.ffm.platform.linux.LinuxLibcFunctions` (Minecraft 26.x) to call
 * `OshiLibcFunctionsStub.findOrThrow`. A Java agent's jar is only visible to the application class
 * loader, not through `java.class.path`, so loaders that build their own class path from that property
 * can't see the stub: Fabric's and Quilt's Knot refuse it ("hasn't been exposed to the game"), and a
 * module layer (Forge's BootstrapLauncher) has no module for it. OSHI then fails to read the CPU and
 * memory, and the crash report's system details are empty.
 *
 * The stub needs nothing but the JDK, so the launcher copies just those classes into a small jar and
 * puts it on the game's class path, where every loader treats it like any other library. The whole
 * agent jar can't go there: it carries an unrelocated javassist that could clash with a mod's.
 */
object AgentStubs {
    /** Class-file name prefixes copied out of MioLibPatcher.jar. */
    val PREFIXES = listOf("com/mio/libpatcher/transformer/oshi/OshiLibcFunctionsStub")

    /** Libraries whose classes MioLibPatcher patches to use the stub. */
    fun needed(libraryNames: List<String>): Boolean =
        libraryNames.any { it.startsWith("com.github.oshi:oshi-core-ffm:") }

    /**
     * Writes [out] with the stub classes from [agentJar], unless it is already newer than the agent.
     * Returns [out], or null when the agent has none of the classes (another MioLibPatcher build).
     */
    fun extract(agentJar: File, out: File): File? {
        if (!agentJar.isFile) return null
        if (out.isFile && out.lastModified() >= agentJar.lastModified() && out.length() > 0) return out
        val tmp = File(out.parentFile, out.name + ".tmp")
        out.parentFile?.mkdirs()
        var copied = 0
        ZipFile(agentJar).use { zip ->
            ZipOutputStream(tmp.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
                zos.write("Manifest-Version: 1.0\nAutomatic-Module-Name: verdant.oshistub\n\n".toByteArray())
                zos.closeEntry()
                zip.entries().asSequence()
                    .filter { e -> !e.isDirectory && e.name.endsWith(".class") && PREFIXES.any { e.name.startsWith(it) } }
                    .forEach { e ->
                        zos.putNextEntry(ZipEntry(e.name))
                        zip.getInputStream(e).use { it.copyTo(zos) }
                        zos.closeEntry()
                        copied++
                    }
            }
        }
        if (copied == 0) { tmp.delete(); out.delete(); return null }
        if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) return null }
        return out
    }
}

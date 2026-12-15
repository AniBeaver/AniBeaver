package org.anibeaver.anibeaver

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopProfileLockTest {
    @Test
    fun occupiedLibraryExitsBeforeStartingDesktopUi() {
        val profile = Files.createTempDirectory("ani-profile-").toFile()
        try {
            val os = System.getProperty("os.name").lowercase()
            val database = when {
                os.contains("win") -> File(profile, "AniBeaver/anibeaver.db")
                os.contains("mac") -> File(profile, "Library/Application Support/AniBeaver/anibeaver.db")
                else -> File(profile, ".anibeaver/anibeaver.db")
            }
            assertNotNull(tryAcquireDesktopProfile(database)).use {
                val java = File(System.getProperty("java.home"), if (os.contains("win")) "bin/java.exe" else "bin/java")
                val output = File(profile, "launch.log")
                val contender = ProcessBuilder(
                    java.path, "-Duser.home=${profile.path}", "-Djava.awt.headless=true",
                    "-cp", System.getProperty("java.class.path"), "org.anibeaver.anibeaver.MainKt",
                ).apply {
                    environment()["HOME"] = profile.path
                    environment()["APPDATA"] = profile.path
                    environment()["XDG_DATA_HOME"] = File(profile, "data").path
                    environment()["XDG_CONFIG_HOME"] = File(profile, "config").path
                    environment().remove("JAVA_TOOL_OPTIONS")
                    environment().remove("JDK_JAVA_OPTIONS")
                    environment().remove("_JAVA_OPTIONS")
                    redirectErrorStream(true)
                    redirectOutput(output)
                }.start()
                try {
                    assertTrue(contender.waitFor(15, TimeUnit.SECONDS), "Duplicate did not exit")
                    assertEquals(0, contender.exitValue(), output.readText())
                    assertTrue("already running for this library" in output.readText(), output.readText())
                    assertTrue(!database.exists(), "Duplicate initialized Room")
                } finally {
                    if (contender.isAlive) {
                        contender.destroyForcibly()
                        contender.waitFor(5, TimeUnit.SECONDS)
                    }
                }
            }
        } finally {
            profile.deleteRecursively()
        }
    }
}

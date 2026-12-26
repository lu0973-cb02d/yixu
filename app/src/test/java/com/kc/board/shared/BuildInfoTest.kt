package com.kc.board.shared

import com.kc.board.BuildConfig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The web page shows [BuildInfo.versionName]; it is written by hand and once stayed behind for six releases. */
class BuildInfoTest {
    @Test fun versionIsTheOneOfThisApp() = assertEquals(BuildConfig.VERSION_NAME, BuildInfo.versionName)

    /** So did the papers that name it: the title of the README and the build notes stood at 2.0.1 up to 2.1.3. */
    @Test fun thePapersNameTheSameVersion() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val title = File(root, "README.md").readLines().first { it.startsWith("# ") }
        Regex("\\d+\\.\\d+\\.\\d+").find(title)?.let { assertEquals("README.md", BuildConfig.VERSION_NAME, it.value) }
        val notes = checkNotNull(Regex("版本为 `([^`]+)`（(\\d+)）").find(File(root, "docs/build.md").readText())) { "docs/build.md names no version" }
        assertEquals("docs/build.md", BuildConfig.VERSION_NAME to BuildConfig.VERSION_CODE.toString(), notes.groupValues[1] to notes.groupValues[2])
    }
}

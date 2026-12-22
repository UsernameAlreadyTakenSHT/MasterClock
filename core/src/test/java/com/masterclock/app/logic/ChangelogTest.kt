package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The in-app changelog, build by build, and the release steps it depends on that nothing else checks:
 * RELEASING.md's list has the version, AppInfo and the five fastlane notes changed together.
 */
class ChangelogTest {

    private val root = File("..")

    private fun gradleValue(module: String, key: String): String =
        Regex("""$key\s*=\s*"?([^"\s]+)"?""").find(File(root, "$module/build.gradle.kts").readText())!!.groupValues[1]

    @Test
    fun `the latest entry is the version being built`() {
        assertEquals(gradleValue("app", "versionName"), AppInfo.CHANGELOG.first().version)
        assertEquals(gradleValue("paper", "versionName"), AppInfo.CHANGELOG.first().version + "-paper")
    }

    @Test
    fun `every build has its store notes for this version`() {
        val code = gradleValue("app", "versionCode")
        assertEquals(code, gradleValue("paper", "versionCode"))
        for (dir in listOf("fastlane", "fastlane-standard", "fastlane-lite", "fastlane-mini", "fastlane-paper")) {
            val notes = File(root, "$dir/metadata/android/en-US/changelogs/$code.txt")
            assertTrue("$notes is missing", notes.isFile)
            assertTrue("$notes is over F-Droid's 500 characters", notes.readText().length <= 500)
        }
    }

    @Test
    fun `every build has notes of its own for the latest release`() {
        // Every release is listed in every build since the shared line was added, so the version alone
        // proved nothing: a build with no notes for this one passed.
        for (flavor in AppFlavor.entries) {
            val latest = AppInfo.changelogFor(flavor).first()
            assertEquals(flavor.name, AppInfo.CHANGELOG.first().version, latest.version)
            assertTrue(flavor.name, latest.notes != listOf(AppInfo.SHARED_ONLY))
        }
    }

    @Test
    fun `E-Ink is told of no import or export, which it never had`() {
        val eInk = AppInfo.changelogFor(AppFlavor.E_INK).flatMap { it.notes }
        assertFalse(eInk.any { "import" in it.lowercase() || "export" in it.lowercase() })
    }

    @Test
    fun `a build reads only its own notes`() {
        // 0.8.39 by name, not the first entry: it was the first when this was written, and the
        // next release, with no Berserk in it, failed the test for being newer.
        val mini = AppInfo.changelogFor(AppFlavor.MINI).single { it.version == "0.8.39" }.notes
        assertFalse(mini.any { "Berserk" in it })
        assertTrue(AppInfo.changelogFor(AppFlavor.COMPLETE).single { it.version == "0.8.39" }.notes.any { "Berserk" in it })
        // 0.8.36 changed the E-Ink build alone: listed everywhere, with its notes only there.
        val eInk = AppInfo.changelogFor(AppFlavor.E_INK).single { it.version == "0.8.36" }
        val complete = AppInfo.changelogFor(AppFlavor.COMPLETE).single { it.version == "0.8.36" }
        assertTrue(eInk.notes.all { it.startsWith("E-Ink") })
        assertEquals(listOf(AppInfo.SHARED_ONLY), complete.notes)
        assertEquals(AppInfo.CHANGELOG.size, AppInfo.changelogFor(AppFlavor.MINI).size)
        // A board and Omni are not in Mini, and their notes are not in its changelog.
        val miniNotes = AppInfo.changelogFor(AppFlavor.MINI).flatMap { it.notes }
        assertFalse(miniNotes.any { "Link board" in it || it.startsWith("Omni") })
        assertTrue(AppInfo.changelogFor(AppFlavor.COMPLETE).flatMap { it.notes }.any { "Link board" in it })
    }

    @Test
    fun `the ticking clock is credited where it is heard, and only there`() {
        // The sound shipped in 0.8.51 with its credit in the README and none in the app.
        val before = FlavorConfig.currentFlavor
        try {
            for (flavor in AppFlavor.entries) {
                FlavorConfig.currentFlavor = flavor
                val credited = AppInfo.credits().any { "Tick-tock" in it.title }
                assertEquals(flavor.name, flavor == AppFlavor.COMPLETE || flavor == AppFlavor.STANDARD, credited)
            }
        } finally {
            FlavorConfig.currentFlavor = before
        }
    }
}

package com.music.laya.desktop

import java.nio.file.Files
import kotlin.test.*

class DesktopVideoBundleTest {
    @Test fun archivePartialExtractionIsRejected() {
        val resources = Files.createTempDirectory("voryve-partial-")
        val exe = resources.resolve("video-helper/QuietScrollVideo.exe")
        Files.createDirectories(exe.parent); Files.createFile(exe)
        assertNull(videoExecutable(resources.toString()))
        for (name in listOf("resources/ui/index.html", "resources/video/player-core.js")) {
            val file = exe.parent.resolve(name); Files.createDirectories(file.parent); Files.createFile(file)
        }
        assertEquals(exe, videoExecutable(resources.toString()))
    }
    @Test fun brokenPackagedResourcesNeverFallBackToUnrelatedDeveloperBuild() {
        val root = Files.createTempDirectory("voryve-dev-")
        val helper = root.resolve("build/video-helper/win-unpacked")
        for (name in listOf("QuietScrollVideo.exe", "resources/ui/index.html", "resources/video/player-core.js")) {
            val file = helper.resolve(name); Files.createDirectories(file.parent); Files.createFile(file)
        }
        assertNotNull(videoExecutable(null, root))
        assertNull(videoExecutable(root.resolve("missing-package").toString(), root))
    }
}

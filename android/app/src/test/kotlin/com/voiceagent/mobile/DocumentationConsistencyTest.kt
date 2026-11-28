package com.voiceagent.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class DocumentationConsistencyTest {
    @Test
    fun `production hardening does not deny the installed toolchain`() {
        val doc = repoFile("docs/production-hardening.md")
        val roadmap = repoFile("roadmap.md")

        assertTrue(roadmap.contains("installed a local toolchain"))
        assertFalse(doc.contains("no Android SDK, Gradle, JDK or device"))
        assertFalse(
            doc.contains("Room KSP compilation, Compose compilation") &&
                doc.contains("still require a local"),
        )
    }

    @Test
    fun `persistence doc does not claim commits are never retried`() {
        val doc = repoFile("docs/persistence.md")
        val roadmap = repoFile("roadmap.md")

        assertTrue(roadmap.contains("Retry transient booking commit failures"))
        assertTrue(roadmap.contains("Final commit retry on hangup"))
        assertFalse(doc.contains("attempts a commit at most once per call"))
    }

    @Test
    fun `admin panel doc does not claim the state machine is rebuilt`() {
        val doc = repoFile("docs/admin-panel.md")
        val roadmap = repoFile("roadmap.md")

        assertTrue(roadmap.contains("updates the running machine instead of rebuilding it"))
        assertFalse(doc.contains("state machine is rebuilt"))
    }

    private fun repoFile(relative: String): String {
        var dir: Path = Paths.get(System.getProperty("user.dir")).toAbsolutePath()
        repeat(8) {
            val candidate = dir.resolve(relative)
            if (Files.isRegularFile(candidate)) return Files.readString(candidate)
            dir = dir.parent ?: error("repository root not found for $relative")
        }
        error("repository file not found: $relative")
    }
}

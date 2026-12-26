package io.github.saltmango.navbeam.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagExporterTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun summarizeCrash_extractsExceptionLine() {
        val temp = File.createTempFile("crash-test", ".log")
        try {
            temp.writeText(
                """
                === NavBeam crash ===
                when=20261125-101500 (123456)
                thread=main
                exception=java.lang.IllegalStateException: Encoder stopped unexpectedly
                """.trimIndent()
            )
            assertEquals(
                "java.lang.IllegalStateException: Encoder stopped unexpectedly",
                DiagExporter.summarizeCrash(temp)
            )
        } finally {
            temp.delete()
        }
    }

    @Test
    fun summarizeCrash_fallsBackToFilenameWhenExceptionLineMissing() {
        val temp = File.createTempFile("crash-noex", ".log")
        try {
            temp.writeText("some partial trace without header")
            assertEquals(temp.name, DiagExporter.summarizeCrash(temp))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun selectPreferredCrashFile_emptyReturnsNull() {
        assertNull(DiagExporter.selectPreferredCrashFile(emptyList()))
    }

    @Test
    fun selectPreferredCrashFile_prefersMatchingCrashLogOverNewerTracelessJvmExit() {
        val crashTs = 1_797_934_858_500L
        val exitTs = 1_797_934_858_956L
        val crashFile = writeLog(
            name = "crash-20261222-155058.log",
            lastModified = 1_000L,
            content = """
                === NavBeam crash ===
                when=20261222-155058 ($crashTs)
                thread=main
                exception=java.lang.NullPointerException: boom

                java.lang.NullPointerException: boom
                    at example.Crash.now(Crash.kt:12)
            """.trimIndent(),
        )
        val exitFile = writeLog(
            name = "crash-exit-20261222-155058.log",
            lastModified = 5_000L,
            content = """
                === NavBeam process exit (ApplicationExitInfo) ===
                when=20261222-155058 ($exitTs)
                exception=JVM_CRASH — crash
                importance=100 status=0
            """.trimIndent(),
        )

        assertEquals(crashFile, DiagExporter.selectPreferredCrashFile(listOf(crashFile, exitFile)))
    }

    @Test
    fun selectPreferredCrashFile_keepsTracelessJvmExitWhenCrashLogIsTooOld() {
        val crashFile = writeLog(
            name = "crash-20261220-100000.log",
            lastModified = 1_000L,
            content = """
                === NavBeam crash ===
                when=20261220-100000 (1797760800000)
                exception=java.lang.IllegalStateException: old crash
            """.trimIndent(),
        )
        val exitFile = writeLog(
            name = "crash-exit-20261222-155058.log",
            lastModified = 5_000L,
            content = """
                === NavBeam process exit (ApplicationExitInfo) ===
                when=20261222-155058 (1797934858956)
                exception=JVM_CRASH — crash
                importance=100 status=0
            """.trimIndent(),
        )

        assertEquals(exitFile, DiagExporter.selectPreferredCrashFile(listOf(crashFile, exitFile)))
    }

    @Test
    fun selectPreferredCrashFile_keepsJvmExitWhenItContainsTraceSection() {
        val ts = 1_797_934_858_956L
        val crashFile = writeLog(
            name = "crash-20261222-155058.log",
            lastModified = 1_000L,
            content = """
                === NavBeam crash ===
                when=20261222-155058 ($ts)
                exception=java.lang.RuntimeException: test
            """.trimIndent(),
        )
        val exitFile = writeLog(
            name = "crash-exit-20261222-155058.log",
            lastModified = 5_000L,
            content = """
                === NavBeam process exit (ApplicationExitInfo) ===
                when=20261222-155058 ($ts)
                exception=JVM_CRASH — crash
                importance=100 status=0

                --- trace / tombstone ---
                thread dump here
            """.trimIndent(),
        )

        assertEquals(exitFile, DiagExporter.selectPreferredCrashFile(listOf(crashFile, exitFile)))
    }

    @Test
    fun selectPreferredCrashFile_keepsNonJvmExitEvenWithinMatchingWindow() {
        val crashTs = 1_797_934_858_000L
        val exitTs = 1_797_934_870_000L
        val crashFile = writeLog(
            name = "crash-20261222-155058.log",
            lastModified = 1_000L,
            content = """
                === NavBeam crash ===
                when=20261222-155058 ($crashTs)
                exception=java.lang.IllegalStateException: earlier crash
            """.trimIndent(),
        )
        val nativeExitFile = writeLog(
            name = "crash-exit-20261222-155110.log",
            lastModified = 5_000L,
            content = """
                === NavBeam process exit (ApplicationExitInfo) ===
                when=20261222-155110 ($exitTs)
                exception=NATIVE_CRASH — SIGSEGV
                importance=100 status=11
            """.trimIndent(),
        )

        assertEquals(nativeExitFile, DiagExporter.selectPreferredCrashFile(listOf(crashFile, nativeExitFile)))
    }

    @Test
    fun selectPreferredCrashFile_picksClosestMatchingCrashLog() {
        val exitTs = 1_797_934_858_956L
        val earlierCrash = writeLog(
            name = "crash-20261222-154958.log",
            lastModified = 1_000L,
            content = """
                === NavBeam crash ===
                when=20261222-154958 (${exitTs - 60_000L})
                exception=java.lang.IllegalStateException: earlier
            """.trimIndent(),
        )
        val exactCrash = writeLog(
            name = "crash-20261222-155058.log",
            lastModified = 2_000L,
            content = """
                === NavBeam crash ===
                when=20261222-155058 (${exitTs - 300L})
                exception=java.lang.IllegalStateException: exact
            """.trimIndent(),
        )
        val exitFile = writeLog(
            name = "crash-exit-20261222-155058.log",
            lastModified = 5_000L,
            content = """
                === NavBeam process exit (ApplicationExitInfo) ===
                when=20261222-155058 ($exitTs)
                exception=JVM_CRASH — crash
                importance=100 status=0
            """.trimIndent(),
        )

        assertEquals(
            exactCrash,
            DiagExporter.selectPreferredCrashFile(listOf(earlierCrash, exactCrash, exitFile)),
        )
    }

    @Test
    fun selectPreferredCrashFile_returnsSingleExitFileWhenNoCrashLogExists() {
        val exitFile = writeLog(
            name = "crash-exit-20261222-155058.log",
            lastModified = 5_000L,
            content = """
                === NavBeam process exit (ApplicationExitInfo) ===
                when=20261222-155058 (1797934858956)
                exception=JVM_CRASH — crash
                importance=100 status=0
            """.trimIndent(),
        )

        assertEquals(exitFile, DiagExporter.selectPreferredCrashFile(listOf(exitFile)))
    }

    private fun writeLog(name: String, lastModified: Long, content: String): File =
        tempDir.newFile(name).apply {
            writeText(content)
            setLastModified(lastModified)
        }
}

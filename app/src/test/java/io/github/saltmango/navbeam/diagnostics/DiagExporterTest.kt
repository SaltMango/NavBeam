package io.github.saltmango.navbeam.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class DiagExporterTest {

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
}

package io.github.saltmango.navbeam.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class DiagReporterTest {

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
                DiagReporter.summarizeCrash(temp)
            )
        } finally {
            temp.delete()
        }
    }
}

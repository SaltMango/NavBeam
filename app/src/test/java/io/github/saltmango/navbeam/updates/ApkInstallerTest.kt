package io.github.saltmango.navbeam.updates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkInstallerTest {

    @Test
    fun signingCertDigestsMatch_requiresMatchingCertificate() {
        val certA = "cert-A-der-bytes".toByteArray()
        val certB = "cert-B-der-bytes".toByteArray()

        assertTrue(ApkInstaller.signingCertDigestsMatch(listOf(certA), listOf(certA)))
        assertFalse(ApkInstaller.signingCertDigestsMatch(listOf(certA), listOf(certB)))
        assertFalse(ApkInstaller.signingCertDigestsMatch(emptyList(), listOf(certA)))
        assertFalse(ApkInstaller.signingCertDigestsMatch(listOf(certA), emptyList()))
    }
}

package com.nuvio.tv.updater

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForkUpdatePolicyTest {
    private fun accepts(pkg: String = "com.nuviodebug.com", version: Long = 200005,
        signers: Set<String> = setOf("fork-cert")) =
        ForkUpdatePolicy.accepts("com.nuviodebug.com", pkg, 200004, version, setOf("fork-cert"), signers)

    @Test fun `newer signed fork update is accepted`() = assertTrue(accepts())
    @Test fun `official app is rejected`() = assertFalse(accepts(pkg = "com.nuvio.tv"))
    @Test fun `different signer is rejected`() = assertFalse(accepts(signers = setOf("other-cert")))
    @Test fun `missing signer is rejected`() = assertFalse(accepts(signers = emptySet()))
    @Test fun `same or older version is rejected`() {
        assertFalse(accepts(version = 200004))
        assertFalse(accepts(version = 200003))
    }
    @Test fun `fork version tags increase numerically`() {
        assertTrue(VersionUtils.isRemoteNewer("v1.0.10", "1.0.9"))
        assertFalse(VersionUtils.isRemoteNewer("watch-history-test-2026-12-31", "1.0.9"))
    }
}

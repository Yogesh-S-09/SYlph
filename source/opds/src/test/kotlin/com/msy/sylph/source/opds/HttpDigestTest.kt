package com.msy.sylph.source.opds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Digest answers checked against the worked examples of RFC 2617 and RFC 7616. */
class HttpDigestTest {

    private fun response(header: String): String = Regex("response=\"([0-9a-f]+)\"").find(header)!!.groupValues[1]

    @Test
    fun rfc2617Md5Example() {
        val challenge = DigestChallenge.parse(
            mapOf(
                "realm" to "testrealm@host.com",
                "qop" to "auth,auth-int",
                "nonce" to "dcd98b7102dd2f0e8b11d0f600bfb0c093",
                "opaque" to "5ccc069c403ebaf9f0171e9517f40e41",
            ),
        )
        assertNotNull(challenge)
        val header = challenge!!.authorization("GET", "/dir/index.html", "Mufasa", "Circle Of Life", cnonce = "0a4f113b")
        assertEquals("6629fae49393a05397450978507c4ef1", response(header))
        assertTrue(header.startsWith("Digest username=\"Mufasa\""))
        assertTrue("nc=00000001" in header)
        assertTrue("qop=auth," in header)
        assertTrue("opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"" in header)
    }

    @Test
    fun rfc7616Sha256AndMd5Examples() {
        val params = mapOf(
            "realm" to "http-auth@example.org",
            "qop" to "auth, auth-int",
            "nonce" to "7ypf/xlj9XXwfDPEoM4URrv/xwf94BcCAzFZH4GiTo0v",
            "opaque" to "FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS",
        )
        val cnonce = "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ"
        val sha = DigestChallenge.parse(params + ("algorithm" to "SHA-256"))!!
        assertEquals(
            "753927fa0e85d155564e2e272a28d1802ca10daf4496794697cf8db5856cb6c1",
            response(sha.authorization("GET", "/dir/index.html", "Mufasa", "Circle of Life", cnonce)),
        )
        val md5 = DigestChallenge.parse(params + ("algorithm" to "MD5"))!!
        assertEquals(
            "8ca523f5e9506fed4657c9700eebdbec",
            response(md5.authorization("GET", "/dir/index.html", "Mufasa", "Circle of Life", cnonce)),
        )
    }

    @Test
    fun countsUpAndReadsStale() {
        val challenge = DigestChallenge.parse(mapOf("Realm" to "calibre", "NONCE" to "abc", "qop" to "auth", "stale" to "TRUE"))!!
        assertTrue(challenge.stale)
        challenge.authorization("GET", "/opds", "u", "p", cnonce = "1")
        assertTrue("nc=00000002" in challenge.authorization("GET", "/opds", "u", "p", cnonce = "1"))
    }

    @Test
    fun withoutQopUsesTheOldFormula() {
        val challenge = DigestChallenge.parse(mapOf("realm" to "r", "nonce" to "n"))!!
        val header = challenge.authorization("GET", "/", "u", "p")
        assertFalse("qop=" in header)
        assertFalse("cnonce=" in header)
    }

    @Test
    fun turnsDownWhatItCannotAnswer() {
        assertNull(DigestChallenge.parse(mapOf("realm" to "r")))
        assertNull(DigestChallenge.parse(mapOf("realm" to "r", "nonce" to "n", "qop" to "auth-int")))
        assertNull(DigestChallenge.parse(mapOf("realm" to "r", "nonce" to "n", "algorithm" to "SHA-512-256")))
    }
}

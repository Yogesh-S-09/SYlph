package com.msy.sylph.source.opds

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * An HTTP Digest challenge (RFC 7616, and RFC 2617 servers) and the answers to it. Calibre's
 * content server asks for Digest on plain http, so that the password never crosses the
 * network: only a hash of it, the server's one-time [nonce] and the request.
 *
 * One challenge answers many requests: each answer counts up the nonce count, until the
 * server says the nonce is [stale] and sends a new challenge.
 */
class DigestChallenge(
    val realm: String,
    val nonce: String,
    val opaque: String?,
    /** MD5, SHA-256, or their "-sess" forms. */
    val algorithm: String,
    /** "auth" when the server offers it (then client nonces and counts are used), else null. */
    val qop: String?,
    /** The server rejected the previous answer only because its nonce had expired. */
    val stale: Boolean,
) {
    private val count = AtomicInteger()

    /**
     * The `Authorization` header answering this challenge for a [method] request of [uri]
     * (the path and query, as sent in the request line).
     */
    fun authorization(method: String, uri: String, user: String, password: String, cnonce: String = newCnonce()): String {
        val hashName = if (algorithm.startsWith("SHA-256", ignoreCase = true)) "SHA-256" else "MD5"
        fun h(text: String): String = hex(MessageDigest.getInstance(hashName).digest(text.toByteArray(Charsets.UTF_8)))

        val nc = "%08x".format(count.incrementAndGet())
        var ha1 = h("$user:$realm:$password")
        if (algorithm.endsWith("-sess", ignoreCase = true)) ha1 = h("$ha1:$nonce:$cnonce")
        val ha2 = h("$method:$uri")
        val response = if (qop != null) h("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else h("$ha1:$nonce:$ha2")

        return buildString {
            append("Digest username=").append(quote(user))
            append(", realm=").append(quote(realm))
            append(", nonce=").append(quote(nonce))
            append(", uri=").append(quote(uri))
            append(", algorithm=").append(algorithm)
            append(", response=").append(quote(response))
            opaque?.let { append(", opaque=").append(quote(it)) }
            if (qop != null) append(", qop=").append(qop).append(", nc=").append(nc).append(", cnonce=").append(quote(cnonce))
        }
    }

    companion object {
        private val random = SecureRandom()
        private val Algorithms = listOf("MD5", "MD5-sess", "SHA-256", "SHA-256-sess")

        /**
         * The challenge in the parameters of a `WWW-Authenticate: Digest …` header (names in any
         * case); null when it can't be answered (no nonce, an unknown algorithm, or only the
         * "auth-int" protection, which needs the request body).
         */
        fun parse(params: Map<String?, String>): DigestChallenge? {
            val p = params.entries.filter { it.key != null }.associate { it.key!!.lowercase() to it.value }
            val nonce = p["nonce"] ?: return null
            val algorithm = p["algorithm"]?.let { a -> Algorithms.firstOrNull { it.equals(a, ignoreCase = true) } ?: return null } ?: "MD5"
            val offered = p["qop"]?.split(',')?.map { it.trim().lowercase() }
            if (offered != null && "auth" !in offered) return null
            return DigestChallenge(
                realm = p["realm"].orEmpty(),
                nonce = nonce,
                opaque = p["opaque"],
                algorithm = algorithm,
                qop = if (offered != null) "auth" else null,
                stale = p["stale"].equals("true", ignoreCase = true),
            )
        }

        private fun newCnonce(): String = ByteArray(8).also(random::nextBytes).let(::hex)

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        private fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

// From Mihon (Apache-2.0, https://github.com/mihonapp/mihon/tree/main/core/common), which
// extensions call into: keep names and signatures as they are there.
package eu.kanade.tachiyomi.network

interface ProgressListener {
    fun update(bytesRead: Long, contentLength: Long, done: Boolean)
}

// From Mihon's source API (Apache-2.0, https://github.com/mihonapp/mihon/tree/main/source-api),
// which extensions are compiled against: keep names and signatures as they are there.
package eu.kanade.tachiyomi.source

/**
 * A factory for creating sources at runtime.
 */
interface SourceFactory {
    /**
     * Create a new copy of the sources
     * @return The created sources
     */
    fun createSources(): List<Source>
}

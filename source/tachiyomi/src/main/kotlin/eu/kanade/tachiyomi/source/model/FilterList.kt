// From Mihon's source API (Apache-2.0, https://github.com/mihonapp/mihon/tree/main/source-api),
// which extensions are compiled against: keep names and signatures as they are there.
package eu.kanade.tachiyomi.source.model


data class FilterList(val list: List<Filter<*>>) : List<Filter<*>> by list {

    constructor(vararg fs: Filter<*>) : this(if (fs.isNotEmpty()) fs.asList() else emptyList())

    override fun equals(other: Any?): Boolean {
        return false
    }

    override fun hashCode(): Int {
        return list.hashCode()
    }
}

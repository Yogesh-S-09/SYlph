package com.msy.sylph.source.api

/** Search filters a source exposes. The UI renders them generically. */
sealed interface Filter {
    val name: String

    data class Header(override val name: String) : Filter
    data class Text(override val name: String, val value: String = "") : Filter
    data class Toggle(override val name: String, val checked: Boolean = false) : Filter
    data class Select(
        override val name: String,
        val options: List<String>,
        val selected: Int = 0,
    ) : Filter

    /** Tri-state include / exclude / ignore (genres, tags). */
    data class TriState(override val name: String, val state: State = State.IGNORE) : Filter {
        enum class State { IGNORE, INCLUDE, EXCLUDE }
    }

    data class Group(override val name: String, val filters: List<Filter>) : Filter
}

data class FilterList(val filters: List<Filter> = emptyList()) : List<Filter> by filters {
    constructor(vararg filters: Filter) : this(filters.toList())
}

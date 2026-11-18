package com.msy.sylph.source.api

import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.SourceId
import kotlinx.coroutines.flow.StateFlow

/**
 * Entry point an extension package exposes. One factory may create several sources
 * (e.g. one per language). Built-in providers implement this too, so built-ins and
 * extensions go through exactly the same registration path.
 */
fun interface SourceFactory {
    fun createSources(): List<Source>
}

/** Live view of every installed source. Implemented in the app; read by Browse/Library. */
interface SourceRegistry {
    val sources: StateFlow<List<Source>>

    fun get(id: SourceId): Source?

    fun sourcesFor(kind: MediaKind): List<Source> = sources.value.filter { kind in it.kinds }
}

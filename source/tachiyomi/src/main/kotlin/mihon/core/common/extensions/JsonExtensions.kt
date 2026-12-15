package mihon.core.common.extensions

import kotlinx.serialization.json.JsonObject

/** An empty JSON object (as Mihon's core has it), the default `memo` of series and chapters. */
val JsonObject.Companion.EMPTY: JsonObject
    get() = JsonObject(emptyMap())

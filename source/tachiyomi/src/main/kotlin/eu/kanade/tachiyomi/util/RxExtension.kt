package eu.kanade.tachiyomi.util

import rx.Observable
import tachiyomi.core.common.util.lang.awaitSingle as rxAwaitSingle

/** Aniyomi's (extensions-lib 14+). */
suspend fun <T> Observable<T>.awaitSingle(): T = rxAwaitSingle()

package tachiyomi.core.common.util.lang

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import rx.Observable
import rx.Subscriber

/** The first item [Observable] gives (sources' older RxJava API). */
suspend fun <T> Observable<T>.awaitSingle(): T = suspendCancellableCoroutine { cont ->
    val subscription = first().subscribe(
        object : Subscriber<T>() {
            override fun onNext(t: T) {
                if (cont.isActive) cont.resume(t)
            }

            override fun onError(e: Throwable) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onCompleted() = Unit
        },
    )
    cont.invokeOnCancellation { subscription.unsubscribe() }
}

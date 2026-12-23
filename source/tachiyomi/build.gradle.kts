plugins {
    alias(libs.plugins.sylph.android.library)
    alias(libs.plugins.kotlin.serialization)
}

// Extensions are compiled against Mihon's source API and call into these libraries; they
// must be on the app's class path (api), at versions that keep their binary interfaces.
dependencies {
    api(project(":core:model"))
    api(project(":source:paperback"))
    api(libs.okhttp)
    api(libs.okhttp.brotli)
    api(libs.okhttp.zstd)
    api(libs.jsoup)
    api(libs.rxjava)
    api(libs.injekt)
    // Aniyomi extensions may serve videos from a local server (HttpServer).
    api(libs.nanohttpd)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.serialization.protobuf)
    api(libs.kotlinx.serialization.json.okio)
    api(libs.androidx.preference)
    api(libs.kotlinx.coroutines.android)
    testImplementation(libs.json)
}

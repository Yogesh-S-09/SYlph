plugins {
    alias(libs.plugins.sylph.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

// The `.tachibk` backup format of Mihon, TachiyomiSY, Aniyomi and Anikku (Apache-2.0 schemas).
dependencies {
    api(libs.kotlinx.serialization.protobuf)
}

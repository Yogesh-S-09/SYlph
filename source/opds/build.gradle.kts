plugins {
    alias(libs.plugins.sylph.jvm.library)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.okhttp)
    implementation(libs.jsoup)
}

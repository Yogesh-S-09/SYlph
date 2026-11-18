plugins {
    alias(libs.plugins.sylph.android.library)
}

dependencies {
    api(project(":core:model"))
    implementation(libs.readium.shared)
    implementation(libs.readium.streamer)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.coroutines.android)
}

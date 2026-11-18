plugins {
    alias(libs.plugins.sylph.android.library)
}

dependencies {
    api(project(":core:model"))
    api(project(":tts:api"))
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.kotlinx.coroutines.android)
}

plugins {
    alias(libs.plugins.sylph.android.library)
}

dependencies {
    api(project(":tts:api"))
    implementation(libs.kotlinx.coroutines.android)
}

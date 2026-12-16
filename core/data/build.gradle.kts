plugins {
    alias(libs.plugins.sylph.android.library)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:database"))
    api(project(":core:backup"))
    api(project(":reader:epub"))
    api(project(":reader:local"))
    api(project(":playback"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.json)
}

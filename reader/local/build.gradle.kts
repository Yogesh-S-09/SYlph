plugins {
    alias(libs.plugins.sylph.android.library)
}

dependencies {
    api(project(":core:model"))
    implementation(libs.junrar)
    implementation(libs.kotlinx.coroutines.android)
}

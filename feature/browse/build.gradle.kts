plugins {
    alias(libs.plugins.sylph.android.compose)
}

dependencies {
    api(project(":source:opds"))
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(libs.coil.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
}

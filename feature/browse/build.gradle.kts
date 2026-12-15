plugins {
    alias(libs.plugins.sylph.android.compose)
}

dependencies {
    api(project(":source:opds"))
    api(project(":source:lnreader"))
    api(project(":source:tachiyomi"))
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(libs.coil.compose)
    // Request headers for covers (sources often need a Referer).
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
}

plugins {
    alias(libs.plugins.sylph.jvm.library)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.okhttp)
    // Android builds get its Android variant (native QuickJS per ABI); this module's unit tests
    // get the desktop one, so plugins can be run in tests on a PC.
    implementation(libs.quickjs.kt)
    // Android has org.json built in; tests on a PC need the library.
    compileOnly(libs.json)
    testImplementation(libs.json)
    testImplementation(libs.kotlinx.coroutines.core)
}

// LivePluginsTest: -Psylph.plugins.dir=<folder of plugin .js files> -Psylph.plugins=a,b
val livePlugins: Map<String, String> = listOf("sylph.plugins.dir", "sylph.plugins")
    .mapNotNull { key -> providers.gradleProperty(key).orNull?.let { key to it } }
    .toMap()

tasks.withType<Test>().configureEach {
    systemProperties(livePlugins)
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    val live = livePlugins.isNotEmpty()
    testLogging { showStandardStreams = live }
    if (live) outputs.upToDateWhen { false }
}

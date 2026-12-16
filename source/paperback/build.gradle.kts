plugins {
    alias(libs.plugins.sylph.jvm.library)
}

// Paperback 0.8 sources (JavaScript bundles built with @paperback/types 0.8), run in the same
// QuickJS sandbox as LNReader plugins with Paperback's `App` API on top (see shim.js).
dependencies {
    api(project(":source:lnreader"))
    api(libs.kotlinx.coroutines.core)
    compileOnly(libs.json)
    testImplementation(libs.json)
}

// LivePaperbackTest: -Psylph.paperback.bundle=<source.js> runs a real source against its site.
val liveBundle: String? = providers.gradleProperty("sylph.paperback.bundle").orNull

tasks.withType<Test>().configureEach {
    liveBundle?.let { systemProperty("sylph.paperback.bundle", it) }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    testLogging { showStandardStreams = liveBundle != null }
    if (liveBundle != null) outputs.upToDateWhen { false }
}

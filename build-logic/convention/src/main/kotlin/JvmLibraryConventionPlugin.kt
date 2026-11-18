import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

/**
 * Pure Kotlin/JVM module — no Android dependency. Use for contracts and models
 * (`:core:model`, `:source:api`, `:tts:api`) so they stay reusable by extensions,
 * tests and, later, a Kotlin Multiplatform port.
 */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")

        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = SylphBuildConfig.JAVA_VERSION
            targetCompatibility = SylphBuildConfig.JAVA_VERSION
        }
        tasks.withType<KotlinCompile>().configureEach {
            compilerOptions.jvmTarget.set(SylphBuildConfig.JVM_TARGET)
        }

        dependencies {
            add("testImplementation", libs.findLibrary("junit").get())
        }
    }
}

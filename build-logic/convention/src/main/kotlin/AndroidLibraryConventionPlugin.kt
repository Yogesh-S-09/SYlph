import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

/**
 * Android library with AGP 9 built-in Kotlin.
 * Namespace is derived from the project path: `:core:designsystem` -> `com.msy.sylph.core.designsystem`.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")

        extensions.configure<LibraryExtension> {
            namespace = "com.msy.sylph" + path.replace(':', '.').replace('-', '_')
            compileSdk = SylphBuildConfig.COMPILE_SDK
            defaultConfig {
                minSdk = SylphBuildConfig.MIN_SDK
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = SylphBuildConfig.JAVA_VERSION
                targetCompatibility = SylphBuildConfig.JAVA_VERSION
            }
        }

        dependencies {
            add("testImplementation", libs.findLibrary("junit").get())
        }
    }
}

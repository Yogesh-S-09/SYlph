pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Injekt, as Mihon's extensions expect it (Mihon's fork).
        maven("https://jitpack.io") {
            content { includeGroup("com.github.mihonapp") }
        }
    }
}

rootProject.name = "SYlph"

// App shell
include(":app")

// Core — shared by every media kind (novel today; manga / anime / video later)
include(":core:model")
include(":core:designsystem")
include(":core:database")
include(":core:data")
include(":core:backup")

// Source framework — media-agnostic contracts every provider/extension implements
include(":source:api")
// OPDS catalogues (Project Gutenberg, Calibre, Kavita, Komga …): feeds, search, downloads
include(":source:opds")
// LNReader plugins (JavaScript, run in QuickJS): web novel sources from repositories the user adds
include(":source:lnreader")
include(":source:paperback")
// Mihon (manga) and Aniyomi (anime) extensions: their source API, and loading their APKs
include(":source:tachiyomi")

// Text-to-speech contracts (Android engine + Windows companion engine implement these)
include(":tts:api")

// Readers — one per InstallmentContent shape (text today; manga pages / video later)
include(":reader:epub")
include(":reader:local")

// Text-to-speech engines and the Media3 playback service
include(":tts:android")
include(":playback")

// Features — one module per top-level area
include(":feature:library")
include(":feature:reader")
include(":feature:browse")
include(":feature:manga")
include(":feature:player")

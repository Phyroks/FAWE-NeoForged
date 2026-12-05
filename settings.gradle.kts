import kotlin.system.exitProcess

pluginManagement {
    repositories {
        gradlePluginPortal()
        maven {
            name = "EngineHub Repository"
            url = uri("https://maven.enginehub.org/repo/")
        }
        maven {
            name = "NeoForged"
            url = uri("https://maven.neoforged.net/releases/")
        }
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositories {
        maven {
            name = "EngineHub Repository"
            url = uri("https://maven.enginehub.org/repo/")
            content {
                excludeGroup("net.kyori")
            }
        }
        mavenCentral()
    }
}

if (!File("$rootDir/.git").exists()) {
    logger.lifecycle("""
    **************************************************************************************
    You need to fork and clone this repository! Don't download a .zip file.
    If you need assistance, consult the GitHub docs: https://docs.github.com/get-started/quickstart/fork-a-repo
    **************************************************************************************
    """.trimIndent()
    ).also { exitProcess(1) }
}

logger.lifecycle("""
*******************************************
 You are building FastAsyncWorldEdit!

 If you encounter trouble:
 1) Read COMPILING.adoc if you haven't yet
 2) Try running 'build' in a separate Gradle run
 3) Use gradlew and not gradle
 4) If you still need help, ask on Discord! https://discord.gg/intellectualsites

 Output files will be in [subproject]/build/libs
*******************************************
""")

rootProject.name = "FastAsyncWorldEdit"

includeBuild("build-logic")

include("worldedit-libs")

// NeoForge branch: block states are stored as int instead of char (more than 65536 states with mods), the Bukkit
// module and its adapters were not ported and are not built here.
listOf("core", "cli").forEach {
    include("worldedit-libs:$it")
    include("worldedit-$it")
}
include("worldedit-libs:core:ap")

include("worldedit-neoforge")


// enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

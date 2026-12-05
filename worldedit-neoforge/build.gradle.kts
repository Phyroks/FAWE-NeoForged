plugins {
    `java-library`
    id("net.neoforged.moddev") version "2.0.149"
}

project.description = "NeoForge"
version = rootProject.version

val minecraftVersion = "1.21.1"
val neoForgeVersion = "21.1.268"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

// ModDevGradle adds project-level repositories, which makes Gradle ignore the ones from settings.gradle.kts.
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

neoForge {
    version = neoForgeVersion

    runs {
        register("server") {
            server()
            // FAWE is server-only; no client run configuration on purpose.
            programArgument("--nogui")
        }
    }

    mods {
        register("worldedit") {
            sourceSet(sourceSets.main.get())
        }
    }
}

dependencies {
    api(project(":worldedit-core"))
}

// Libraries FAWE needs at runtime (mirrors what worldedit-bukkit shades), minus what Minecraft already ships.
// Paper provides Adventure; NeoForge does not, so we bring it ourselves.
val faweRuntime: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    // Excludes are declared on the dependency, NOT on the configuration: configuration-level excludes are
    // inherited by additionalRuntimeClasspath and would strip e.g. log4j from NeoForge itself.
    faweRuntime(project(":worldedit-core")) {
        exclude(group = "com.google.guava")
        exclude(group = "com.google.code.gson")
        exclude(group = "it.unimi.dsi")
        exclude(group = "org.apache.logging.log4j")
        exclude(group = "org.slf4j")
        exclude(group = "com.google.code.findbugs")
        // Only antlr4-runtime is needed (same as the Paper jar), not the ANTLR tool and its dependencies.
        exclude(group = "org.antlr", module = "antlr4")
        exclude(group = "org.antlr", module = "ST4")
        exclude(group = "org.antlr", module = "antlr-runtime")
        exclude(group = "com.ibm.icu")
        exclude(group = "org.abego.treelayout")
    }
    // lz4: NOT added. Minecraft 1.21.1 ships org.lz4:lz4-java:1.8.0 with the same net.jpountz classes as
    // the at.yawk fork FAWE uses elsewhere; only one may exist at runtime, so Minecraft's is used.
    faweRuntime(libs.sparsebitset) { isTransitive = false }
    faweRuntime(libs.parallelgzip) { isTransitive = false }
    faweRuntime(libs.paster) { isTransitive = false }
    faweRuntime(libs.adventureApi)
    faweRuntime(libs.adventureMiniMessage)
    // adventure-api's module-info requires org.jetbrains.annotations, but it is not a POM dependency
    // (Paper provides it). Without it the NeoForge module layer fails to resolve.
    faweRuntime("org.jetbrains:annotations:26.1.0")
}

configurations.named("additionalRuntimeClasspath") {
    extendsFrom(faweRuntime)
}

// worldedit-core pins newer Guava/Gson/FastUtil (matching current Paper). On a NeoForge 1.21.1 server only
// the versions shipped with Minecraft exist at runtime, so we must compile against exactly those.
configurations.configureEach {
    resolutionStrategy {
        force(
            "com.google.guava:guava:32.1.2-jre",
            "com.google.guava:failureaccess:1.0.1",
            "com.google.code.gson:gson:2.10.1",
            "it.unimi.dsi:fastutil:8.5.12",
        )
    }
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf(
        "version" to project.version.toString(),
        "minecraftVersion" to minecraftVersion,
        "neoForgeVersion" to neoForgeVersion,
    )
    inputs.properties(props)
    filesMatching("META-INF/neoforge.mods.toml") {
        expand(props)
    }
}

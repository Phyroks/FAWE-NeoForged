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
        register("fastasyncworldedit") {
            sourceSet(sourceSets.main.get())
        }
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

plugins {
    `java-library`
    id("net.neoforged.moddev") version "2.0.149"
    id("com.gradleup.shadow")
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

// Dev-only test mod "fawe_devprobe" (blocks that count onPlace/onRemove/...), loaded by runServer to verify the
// mod-callback pass (NeoForgeBlockCallbacks). Not part of the FAWE jar.
val devprobe: SourceSet = sourceSets.create("devprobe")

dependencies {
    // /faweprobe stress drives FAWE edit sessions from several threads through the WorldEdit API
    "devprobeCompileOnly"(project(":worldedit-core"))
    // /faweprobe permtest adapts a fake player with the mod's NeoForgeAdapter
    "devprobeCompileOnly"(sourceSets.main.get().output)
}

neoForge {
    version = neoForgeVersion
    addModdingDependenciesTo(devprobe)

    runs {
        register("server") {
            server()
            // FAWE is server-only; no client run configuration on purpose.
            programArgument("--nogui")
        }
        // Benchmark baseline: same NeoForge server without FAWE, with upstream WorldEdit (and test mods) in
        // run-we/mods. Not loaded: this project's mods (FAWE uses the same mod id "worldedit").
        register("weServer") {
            server()
            gameDirectory = project.file("run-we")
            loadedMods = emptySet()
            programArgument("--nogui")
        }
    }

    mods {
        register("worldedit") {
            sourceSet(sourceSets.main.get())
        }
        register("fawe_devprobe") {
            sourceSet(devprobe)
        }
    }
}

dependencies {
    api(project(":worldedit-core"))
    // Optional: permissions from LuckPerms when it is installed (LuckPermsPermissionsProvider); provided by LuckPerms
    compileOnly("net.luckperms:api:5.4")
    // /faweprobe permtest loads the fake player's LuckPerms user
    "devprobeCompileOnly"("net.luckperms:api:5.4")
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
    // FAWE's history database (RollbackOptimizedHistory, used for //undo and //rollback) needs SQLite.
    // Paper ships the driver; NeoForge does not. slf4j-api is provided by Minecraft.
    faweRuntime("org.xerial:sqlite-jdbc:3.54.1.0") { isTransitive = false }
}

// worldedit-core and worldedit-libs:core share a package (FAWE overrides StyleSerializer in
// ...text.serializer.gson). In NeoForge's module layer a package may only live in one module, so - like the
// Paper jar - both are merged into a single jar. worldedit-core comes first so FAWE's overrides win.
evaluationDependsOn(":worldedit-core")
evaluationDependsOn(":worldedit-libs:core")

val faweCoreJar by tasks.registering(Jar::class) {
    archiveFileName.set("fawe-core-merged.jar")
    destinationDirectory.set(layout.buildDirectory.dir("fawe-dev"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    val coreJar = project(":worldedit-core").tasks.named<Jar>("jar").flatMap { it.archiveFile }
    val libsJar = project(":worldedit-libs:core").tasks.named<Jar>("jar").flatMap { it.archiveFile }
    from(coreJar.map { zipTree(it) })
    from(libsJar.map { zipTree(it) })
    exclude("META-INF/MANIFEST.MF", "module-info.class")
}

// Merged FAWE core + external libraries (without the two project jars, which are in the merged jar). Only for the
// FAWE run: the weServer baseline brings upstream WorldEdit, whose bundled Rhino clashes with ours.
val faweDevClasspath: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = false
}

dependencies {
    faweDevClasspath(files(faweCoreJar))
    faweDevClasspath(files(faweRuntime.incoming.artifactView {
        componentFilter { it !is ProjectComponentIdentifier }
    }.files))
}

neoForge.runs.named("server") {
    additionalRuntimeClasspathConfiguration.extendsFrom(faweDevClasspath)
}

// A file collection in additionalRuntimeClasspath does not carry the task dependency into the run tasks,
// so without this a changed worldedit-core would silently run with a stale merged jar.
tasks.matching { it.name == "prepareServerRun" || it.name == "runServer" }.configureEach {
    dependsOn(faweCoreJar)
}

// ---------------------------------------------------------------------------------------------------------------
// Release jar: FAWE-NeoForged-<version>.jar, runs on a plain NeoForge server.
// - mod code + merged FAWE core (one jar, see faweCoreJar) + pure-Java libraries, relocated under
//   com.fastasyncworldedit.libs so they cannot clash with copies in other mods
// - sqlite-jdbc and zstd-jni load native code via JNI and cannot be relocated: they are nested as NeoForge
//   jar-in-jar libraries, so NeoForge picks one version if another mod ships them too
// - licenses: FAWE's LICENSE.txt/NOTICE.txt (GPL-3.0) in META-INF, those of the bundled libraries in
//   META-INF/licenses/<library>/ (several libraries use the same file names, so they would replace each other)
// ---------------------------------------------------------------------------------------------------------------
val nativeLibraries = listOf("org.xerial:sqlite-jdbc", "com.github.luben:zstd-jni")

dependencies {
    "jarJar"("org.xerial:sqlite-jdbc:3.54.1.0")
    "jarJar"(libs.zstd)
}

val bundledLibraries = faweRuntime.incoming.artifactView {
    componentFilter { it is ModuleComponentIdentifier }
}.artifacts

val thirdPartyLicenses = tasks.register<Sync>("thirdPartyLicenses") {
    description = "Collects the license files of the libraries in the release jar, one directory per library."
    into(layout.buildDirectory.dir("third-party-licenses"))
    inputs.files(bundledLibraries.artifactFiles)
    for (artifact in bundledLibraries.resolvedArtifacts.get()) {
        val module = (artifact.id.componentIdentifier as ModuleComponentIdentifier).module
        from(zipTree(artifact.file)) {
            include("LICENSE*", "NOTICE*", "COPYING*", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/COPYING*")
            eachFile { path = "$module/$name" }
            includeEmptyDirs = false
        }
    }
}

// Step 1: everything shadowed together, without any license files (the libraries' would overwrite each other)
val releaseShadowJar = tasks.register<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("releaseShadowJar") {
    description = "Builds the release jar without license files (see releaseJar)."
    archiveFileName.set("FAWE-NeoForged-${project.version}-nolicenses.jar")
    destinationDirectory.set(layout.buildDirectory.dir("tmp/releaseShadowJar"))
    from(sourceSets.main.map { it.output })
    from(faweCoreJar.map { zipTree(it.archiveFile) })
    from(tasks.named("jarJar"))
    configurations = listOf(faweRuntime)
    manifest.from(tasks.jar.get().manifest)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    mergeServiceFiles()
    dependencies {
        // already in the merged core jar
        exclude(project(":worldedit-core"))
        exclude(project(":worldedit-libs:core"))
        nativeLibraries.forEach { exclude(dependency("$it:.*")) }
        // annotations only
        exclude(dependency("org.jetbrains:annotations:.*"))
        exclude(dependency("org.jspecify:jspecify:.*"))
    }
    val libs = "com.fastasyncworldedit.libs"
    relocate("net.kyori", "$libs.kyori")
    relocate("org.antlr.v4", "$libs.antlr4")
    relocate("org.mozilla", "$libs.mozilla")
    relocate("org.yaml.snakeyaml", "$libs.snakeyaml")
    relocate("org.json.simple", "$libs.jsonsimple")
    relocate("com.sk89q.jchronic", "$libs.jchronic")
    relocate("net.royawesome.jlibnoise", "$libs.jlibnoise")
    relocate("com.intellectualsites.paster", "$libs.paster")
    relocate("com.zaxxer", "$libs.zaxxer")
    relocate("org.anarres", "$libs.anarres")
    exclude("module-info.class", "META-INF/versions/*/module-info.class", "META-INF/maven/**",
        "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA",
        "LICENSE*", "NOTICE*", "COPYING*", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/COPYING*")
}

// Step 2: add FAWE's license (GPL-3.0) and the libraries' licenses, each in its own place
val releaseJar = tasks.register<Zip>("releaseJar") {
    group = "build"
    description = "Builds the standalone FAWE NeoForged jar for NeoForge servers."
    archiveFileName.set("FAWE-NeoForged-${project.version}.jar")
    destinationDirectory.set(layout.buildDirectory.dir("libs"))
    from(releaseShadowJar.map { zipTree(it.archiveFile) })
    from(rootProject.files("LICENSE.txt", "NOTICE.txt")) {
        into("META-INF")
    }
    from(thirdPartyLicenses) {
        into("META-INF/licenses")
    }
    from("src/release/licenses") {
        into("META-INF/licenses")
    }
}

tasks.named("assemble") {
    dependsOn(releaseJar)
}

// The shadow plugin's default task would bundle the whole runtime classpath (Minecraft included); releaseJar replaces it
tasks.named("shadowJar") {
    enabled = false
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

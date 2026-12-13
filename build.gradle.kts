import xyz.jpenilla.runpaper.task.RunServer

plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.1.0"
    id("com.modrinth.minotaur") version "2.10.0"
    id("io.papermc.hangar-publish-plugin") version "0.1.4"
}

group = "dev.zorve"
// Release builds pass the version from the git tag: gradlew build -PreleaseVersion=0.1.0
version = providers.gradleProperty("releaseVersion").getOrElse("0.1.0-SNAPSHOT")
description = "Trims unused chunks by InhabitedTime, with claim protection"

// Oldest Minecraft line we compile against. Compiling against the oldest supported API
// keeps us from using methods that only exist on newer servers.
val paperApiVersion = "1.20.6-R0.1-SNAPSHOT"
// Server versions for the local test tasks. Override with -PmcVersion=26.3
val testMcVersion = providers.gradleProperty("mcVersion").getOrElse("1.21.11")

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    // Claim plugin APIs. Each repo is limited to its own group so Gradle never asks it for anything else.
    maven("https://maven.enginehub.org/repo/") {
        content {
            includeGroup("com.sk89q.worldguard")
            includeGroup("com.sk89q.worldedit")
            // WorldEdit's POM imports this BOM
            includeGroup("org.enginehub.lin-bus")
        }
    }
    maven("https://repo.glaremasters.me/repository/bloodshot/") {
        content { includeGroup("com.griefdefender") }
    }
    maven("https://jitpack.io") {
        content { includeGroup("com.github.GriefPrevention") }
    }
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    // Shipped by the server itself (vanilla uses it for LZ4 region compression), so never shade it.
    // Same net.jpountz package in every version we support.
    compileOnly("at.yawk.lz4:lz4-java:1.8.1")

    // Claim plugins. Only their APIs are compiled against; the plugins themselves are optional at runtime
    // and their classes are only touched when the plugin is enabled. Non-transitive so their own
    // dependencies (older Bukkit APIs and so on) never leak onto our classpath.
    compileOnly("com.griefdefender:api:2.1.1-SNAPSHOT") { isTransitive = false }
    compileOnly("com.github.GriefPrevention:GriefPrevention:16.18.8") { isTransitive = false }
    // WorldGuard/WorldEdit: the oldest releases for 1.20.x that run on Java 21 (7.0.22 / 7.4.x need Java 25).
    // The few calls we make have the same signatures up to WorldGuard 7.0.22 and WorldEdit 7.4.6.
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.10") { isTransitive = false }
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.10") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.3.0") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.3.0") { isTransitive = false }

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("at.yawk.lz4:lz4-java:1.8.1")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

// Test servers run on Java 25 so the same launcher works for 1.21.x and 26.x.
val serverLauncher = javaToolchains.launcherFor {
    languageVersion = JavaLanguageVersion.of(25)
}

tasks {
    compileJava {
        options.encoding = "UTF-8"
        options.release = 21
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial"))
    }

    processResources {
        val props = mapOf("version" to project.version, "description" to project.description)
        inputs.properties(props)
        filteringCharset = "UTF-8"
        filesMatching("plugin.yml") {
            expand(props)
        }
    }

    test {
        useJUnitPlatform()
    }

    jar {
        // Only the shaded jar is the real plugin jar.
        enabled = false
    }

    shadowJar {
        archiveBaseName = "ChunkDust"
        archiveClassifier = ""
        // We don't touch server internals, so tell Paper (1.20.5 to 1.21.11) to skip remapping the jar.
        manifest.attributes["paperweight-mappings-namespace"] = "mojang"
    }

    assemble {
        dependsOn(shadowJar)
    }

    runServer {
        minecraftVersion(testMcVersion)
        runDirectory(file("run/paper-$testMcVersion"))
        javaLauncher = serverLauncher
        jvmArgs("-Xms1G", "-Xmx2G", "-Dcom.mojang.eula.agree=true")
    }

    // Local Leaf test server. Download a Leaf jar yourself and pass its path:
    //   gradlew runLeaf -PleafJar=C:/path/to/leaf.jar
    register<RunServer>("runLeaf") {
        group = "run paper"
        description = "Runs a Leaf test server with the plugin (needs -PleafJar=<path>)"
        val leafJar = providers.gradleProperty("leafJar")
        onlyIf("needs -PleafJar=<path to a Leaf server jar>") { leafJar.isPresent }
        if (leafJar.isPresent) {
            serverJar(file(leafJar.get()))
        }
        pluginJars(shadowJar.flatMap { it.archiveFile })
        runDirectory(file("run/leaf"))
        javaLauncher = serverLauncher
        jvmArgs("-Xms1G", "-Xmx2G", "-Dcom.mojang.eula.agree=true")
    }
}

// Local Folia test server: gradlew runFolia (override the version with -PfoliaVersion=1.21.11)
val testFoliaVersion = providers.gradleProperty("foliaVersion").getOrElse("26.3")
runPaper.folia.registerTask {
    minecraftVersion(testFoliaVersion)
    runDirectory(file("run/folia-$testFoliaVersion"))
    javaLauncher = serverLauncher
    jvmArgs("-Xms1G", "-Xmx2G", "-Dcom.mojang.eula.agree=true")
}

// Publishing. The release workflow runs these after a version tag; see .github/workflows/release.yml.
// Minecraft versions come from gradle.properties so every site gets the same list.
val mcVersions = providers.gradleProperty("mcVersions").get().split(",").map { it.trim() }.filter { it.isNotEmpty() }
val versionString = project.version.toString()
// 1.2.0 is a release, 1.2.0-beta.1 or 1.2.0-rc.1 a beta, 1.2.0-alpha.1 an alpha
val releaseKind = versionString.substringAfter('-', "").lowercase().let {
    when {
        it.isEmpty() -> "release"
        "alpha" in it -> "alpha"
        else -> "beta"
    }
}
val changelogText = providers.gradleProperty("changelog")
    .map { path -> file(path).takeIf { it.isFile }?.readText()?.trim().orEmpty() }
    .map { it.ifEmpty { "ChunkDust $versionString" } }
    .orElse("ChunkDust $versionString")

modrinth {
    // Token comes from the MODRINTH_TOKEN environment variable.
    projectId = "chunkdust"
    versionNumber = versionString
    versionName = "ChunkDust $versionString"
    versionType = releaseKind
    uploadFile.set(tasks.shadowJar)
    gameVersions.addAll(mcVersions)
    loaders.addAll("paper", "purpur", "folia")
    changelog = changelogText
    // gradlew modrinth -PpublishDryRun prints what would be uploaded without uploading
    debugMode = providers.gradleProperty("publishDryRun").isPresent
}

hangarPublish {
    publications.register("plugin") {
        version = versionString
        id = "ChunkDust"
        channel = if (releaseKind == "release") "Release" else "Beta"
        changelog = changelogText
        apiKey = providers.environmentVariable("HANGAR_API_KEY")
        platforms {
            paper {
                jar = tasks.shadowJar.flatMap { it.archiveFile }
                platformVersions = mcVersions
            }
        }
    }
}

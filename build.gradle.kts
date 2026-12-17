import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

fun prop(key: String) = properties[key]?.toString()

fun declaredVersion(): String =
    File(rootDir, "gradle.properties").readLines()
        .firstOrNull { it.startsWith("version=") }
        ?.substringAfter("=")
        ?.trim()
        ?: version.toString()

buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin", "kotlin-gradle-plugin", properties["kotlin_version"].toString())
    }
}

plugins {
    kotlin("jvm") version "2.3.21" apply false
    id("net.researchgate.release") version "3.1.0"
    id("org.jreleaser") version "1.15.0"
    id("java-library")
    id("maven-publish")
    id("signing")
}

defaultTasks("clean", "build")

release {
    failOnCommitNeeded = true
    failOnPublishNeeded = false
    failOnSnapshotDependencies = true
    failOnUnversionedFiles = true
    failOnUpdateNeeded = false
    revertOnFail = true

    git {
        requireBranch = "main"
        pushToRemote = "origin"
    }
}

jreleaser {
    signing {
        active.set(org.jreleaser.model.Active.NEVER)
    }

    project {
        description.set("Kotlin idiomatic framework for improved JVM/Application development")
        copyright.set("Sejal Patel")
    }

    release {
        generic {
            enabled.set(true)
            skipRelease.set(true)
        }
    }

    deploy {
        maven {
            mavenCentral {
                create("sonatype") {
                    active.set(org.jreleaser.model.Active.ALWAYS)
                    url.set("https://central.sonatype.com/api/v1/publisher")
                    sign.set(false)
                    stagingRepository("build/staging-deploy")
                }
            }
        }
    }
}

tasks {
    val modules = listOf("tekniq-core", "tekniq-cache", "tekniq-jdbc", "tekniq-rest")

    val updateReadmeVersions by registering {
        group = "documentation"
        description = "Rewrite the version in every README dependency snippet to the declared version. Release versions only."
        doLast {
            val releaseVersion = declaredVersion()
            check(!releaseVersion.endsWith("-SNAPSHOT")) {
                "updateReadmeVersions needs a release version, but gradle.properties declares $releaseVersion. " +
                    "Run it through the release task instead."
            }
            val readme = rootProject.file("README.md")
            val text = readme.readText()
            val mavenPattern = Regex("""(<artifactId>tekniq-(?:core|cache|jdbc|rest)</artifactId>\s*<version>)[^<]+(</version>)""")
            val gradlePattern = Regex("""(io\.tekniq:tekniq-(?:core|cache|jdbc|rest):)[^"]+""")
            val mavenCount = mavenPattern.findAll(text).count()
            val gradleCount = gradlePattern.findAll(text).count()
            check(mavenCount == 4 && gradleCount == 4) {
                "Expected 4 Maven and 4 Gradle snippets in README.md, found $mavenCount and $gradleCount."
            }
            val updated = gradlePattern.replace(
                mavenPattern.replace(text) { "${it.groupValues[1]}$releaseVersion${it.groupValues[2]}" }
            ) { "${it.groupValues[1]}$releaseVersion" }
            if (updated != text) readme.writeText(updated)
        }
    }

    val verifyReadmeVersions by registering {
        group = "documentation"
        description = "Fail when a README dependency snippet does not carry the latest released version."
        doLast {
            val currentVersion = declaredVersion()
            val expected = if (currentVersion.endsWith("-SNAPSHOT")) {
                val process = ProcessBuilder("git", "describe", "--tags", "--abbrev=0")
                    .apply {
                        directory(rootDir)
                        redirectErrorStream(true)
                    }.start()
                val output = process.inputStream.bufferedReader().readText().trim()
                check(process.waitFor() == 0) { "git describe failed: $output" }
                output
            } else {
                currentVersion
            }
            check(expected.isNotBlank()) { "Could not determine the latest released version from git tags." }
            val text = rootProject.file("README.md").readText()
            val snippets =
                Regex("""<artifactId>(tekniq-\w+)</artifactId>\s*<version>([^<]+)</version>""").findAll(text)
                    .map { "Maven ${it.groupValues[1]}" to it.groupValues[2] }.toList() +
                    Regex("""implementation "io\.tekniq:(tekniq-\w+):([^"]+)"""").findAll(text)
                        .map { "Gradle ${it.groupValues[1]}" to it.groupValues[2] }.toList()
            check(snippets.size == 8) { "Expected 8 dependency snippets in README.md, found ${snippets.size}." }
            val mismatches = snippets.filter { it.second != expected }
            check(mismatches.isEmpty()) {
                "README.md versions do not match $expected:\n" +
                    mismatches.joinToString("\n") { "  ${it.first} has ${it.second}" }
            }
        }
    }

    "beforeReleaseBuild" {
        dependsOn(updateReadmeVersions)
        modules.forEach { dependsOn(":$it:test") }
    }

    named("check") {
        dependsOn(verifyReadmeVersions)
    }

    named("jreleaserDeploy") {
        modules.forEach { dependsOn(":$it:publish") }
    }

    "afterReleaseBuild" {
        dependsOn("jreleaserDeploy")
    }

    withType<Wrapper> {
        gradleVersion = "9.4.1"
        distributionType = Wrapper.DistributionType.BIN
    }
}

allprojects {
    apply(plugin = "kotlin")
    apply<JavaLibraryPlugin>()
    apply<SigningPlugin>()
    apply<MavenPublishPlugin>()

    group = "io.tekniq"

    repositories {
        mavenCentral()
    }

    dependencies {
        implementation(kotlin("stdlib"))
        implementation(kotlin("stdlib-jdk8"))
        implementation(kotlin("reflect"))

        testImplementation(kotlin("test"))
        testImplementation("io.kotest:kotest-runner-junit5:${properties["kotest_version"]}")
        testImplementation("io.kotest:kotest-assertions-core:${properties["kotest_version"]}")
        testImplementation("io.kotest:kotest-property:${properties["kotest_version"]}")
        testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        testImplementation("ch.qos.logback", "logback-classic", prop("logback_version"))
    }


    tasks {
        withType<KotlinCompile> {
            compilerOptions {
                jvmTarget = JvmTarget.JVM_21
                apiVersion = KotlinVersion.KOTLIN_2_3
                languageVersion = KotlinVersion.KOTLIN_2_3
                javaParameters = true
                suppressWarnings = true
            }
        }

        withType<Sign>().configureEach {
            onlyIf { !version.toString().endsWith("-SNAPSHOT") }
        }

        withType<Test> {
            useJUnitPlatform()
        }
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
        withJavadocJar()
        withSourcesJar()
    }

    publishing {
        publications {
            create<MavenPublication>("maven") {
                from(components["java"])

                pom {
                    name.set(project.name)
                    packaging = "jar"
                    description.set("Kotlin idiomatic framework for improved JVM/Application development")
                    url.set("https://github.com/sepatel/tekniq")

                    scm {
                        connection.set("scm:git:git://github.com/sepatel/tekniq.git")
                        developerConnection.set("scm:git:git://github.com/sepatel/tekniq")
                        url.set("https://github.com/sepatel/tekniq")
                    }

                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://raw.githubusercontent.com/sepatel/tekniq/main/LICENSE")
                        }
                    }

                    developers {
                        developer {
                            id.set("sepatel")
                            name.set("Sejal Patel")
                            email.set("sejal@tekniq.io")
                        }
                    }
                }
            }
        }
        repositories {
            maven {
                name = "staging"
                url = uri(rootProject.layout.buildDirectory.dir("staging-deploy"))
            }
        }
    }

    signing {
        useGpgCmd()
        isRequired = true
        sign(publishing.publications)
    }
}

project(":tekniq-cache") {
    dependencies {
        implementation(project(":tekniq-core"))
        implementation("com.github.ben-manes.caffeine", "caffeine", prop("caffeine_version"))
    }
}
project(":tekniq-jdbc") {
    dependencies {
        implementation(project(":tekniq-core"))
        testImplementation("org.hsqldb:hsqldb:2.7.4")
    }
}
project(":tekniq-rest") {
    dependencies {
        implementation("com.fasterxml.jackson.core", "jackson-core", prop("jackson_version"))
        implementation("com.fasterxml.jackson.module", "jackson-module-kotlin", prop("jackson_version"))
        testImplementation("io.javalin:javalin:7.2.0")
        testImplementation("ch.qos.logback:logback-classic:${properties["logback_version"]}")
    }
}

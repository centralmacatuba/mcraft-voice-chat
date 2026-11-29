buildscript {
    // Keep the scanner's large tool classpath out of ordinary builds. It is resolved
    // only by the dedicated audit workflow using -PdependencyAudit.
    if (gradle.startParameter.projectProperties.containsKey("dependencyAudit")) {
        repositories {
            gradlePluginPortal()
        }
        dependencies {
            classpath("org.owasp:dependency-check-gradle:13.0.0")
        }
    }
}

plugins {
    java
}

// Dependency-Check is deliberately opt-in: regular builds retain their existing
// dependency-verification graph; the security workflow enables the scanner explicitly.
if (gradle.startParameter.projectProperties.containsKey("dependencyAudit")) {
    apply(plugin = "org.owasp.dependencycheck")

    // Keep the plugin configuration in this build script. An applied Kotlin script
    // does not inherit the buildscript classpath used to load the plugin.
    configure<org.owasp.dependencycheck.gradle.extension.DependencyCheckExtension> {
        formats = listOf("HTML", "JSON", "SARIF")
        scanConfigurations = listOf(
            "compileClasspath",
            "runtimeClasspath",
            "testCompileClasspath",
            "testRuntimeClasspath",
        )
        skipTestGroups = false
        failBuildOnCVSS = 7.0f
        failOnError = true
        outputDirectory = layout.buildDirectory.dir("reports/dependency-check").get().asFile
        suppressionFile = layout.projectDirectory.file("config/dependency-check-suppressions.xml").asFile.absolutePath

        // The key is optional; never place it in source control or print it in logs.
        System.getenv("NVD_API_KEY")?.takeIf(String::isNotBlank)?.let { key ->
            nvd {
                apiKey = key
            }
        }
    }
}

group = "io.centralmacatuba.mcraft"

val snapshotVersion = providers.fileContents(layout.projectDirectory.file("version.txt"))
    .asText
    .map { it.trim() + "-SNAPSHOT" }

version = providers.gradleProperty("pluginVersion")
    .orElse(snapshotVersion)
    .get()

// Capture the resolved version during configuration; do not access Project from the task action.
val pluginVersionForResources = project.version.toString()

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    // Paper provides Gson at runtime; compileOnly avoids bundling a conflicting copy in the plugin JAR.
    compileOnly("com.google.code.gson:gson:2.13.2")

    testImplementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("com.google.code.gson:gson:2.13.2")
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.116.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")

    constraints {
        // Paper currently brings Guava transitively; keep every resolved classpath on a patched release.
        compileOnly("com.google.guava:guava:33.8.0-jre") {
            because("Fixes CVE-2026-102554; keep the Paper compile classpath on a patched Guava release.")
        }
        testImplementation("com.google.guava:guava:33.8.0-jre") {
            because("Keep the Paper test classpath on the same patched Guava release.")
        }
    }
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.test {
    useJUnitPlatform()
}

tasks.register("verifyGuavaResolution") {
    group = "verification"
    description = "Ensures Paper compile and test classpaths resolve only the patched Guava version."
    doLast {
        val expected = "33.8.0-jre"
        listOf(configurations.compileClasspath.get(), configurations.testRuntimeClasspath.get()).forEach { classpath ->
            val versions = classpath.incoming.resolutionResult.allComponents
                .mapNotNull { component ->
                    component.moduleVersion?.takeIf {
                        it.group == "com.google.guava" && it.name == "guava"
                    }?.version
                }.toSet()
            check(versions == setOf(expected)) {
                "Expected only com.google.guava:guava:$expected in ${classpath.name}, found: $versions"
            }
        }
    }
}

tasks.check {
    dependsOn("verifyGuavaResolution")
}

tasks.processResources {
    filteringCharset = "UTF-8"
    inputs.property("pluginVersion", pluginVersionForResources)
    filesMatching("plugin.yml") {
        expand("version" to pluginVersionForResources)
    }
}

tasks.jar {
    archiveBaseName.set("McraftVoiceChat")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(rootProject.file("LICENSE")) {
        into("META-INF")
    }
}


// Resolve every configuration included in the security scan while generating
// dependency-verification metadata. The help task alone only resolves buildscript
// plugin dependencies and misses project compile/runtime POMs and artifacts.
if (gradle.startParameter.projectProperties.containsKey("dependencyAudit")) {
    tasks.register("resolveAuditConfigurations") {
        group = "verification"
        description = "Resolves all project configurations and their Maven POM metadata for OWASP Dependency-Check."
        doLast {
            val configurationNames = listOf(
                "compileClasspath",
                "runtimeClasspath",
                "testCompileClasspath",
                "testRuntimeClasspath",
            )
            val moduleCoordinates = linkedSetOf<String>()

            configurationNames.forEach { configurationName ->
                val configuration = configurations.getByName(configurationName)
                configuration.incoming.resolutionResult.allComponents
                    .filter { it.id is org.gradle.api.artifacts.component.ModuleComponentIdentifier }
                    .mapNotNull { it.moduleVersion }
                    .forEach { module ->
                        moduleCoordinates += "${module.group}:${module.name}:${module.version}"
                    }
                val resolvedFiles = configuration.resolve()
                logger.lifecycle("Resolved $configurationName: ${resolvedFiles.size} files")
            }

            // Gradle may prefer .module metadata and therefore never download the POM.
            // Dependency-Check's Maven analyzer also reads POMs, so resolve each as an
            // explicit artifact to let --write-verification-metadata record its SHA-256.
            val pomDependencies = moduleCoordinates.map { coordinate ->
                dependencies.create("$coordinate@pom")
            }
            if (pomDependencies.isNotEmpty()) {
                val pomFiles = configurations.detachedConfiguration(*pomDependencies.toTypedArray()).resolve()
                logger.lifecycle("Resolved Maven POM metadata: ${pomFiles.size} files")
            }
        }
    }
}

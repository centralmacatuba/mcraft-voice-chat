buildscript {
    // Keep the scanner's large tool classpath out of ordinary builds. It is resolved
    // only by the dedicated audit workflow using -PdependencyAudit.
    if (gradle.startParameter.projectProperties.containsKey("dependencyAudit")) {
        repositories {
            gradlePluginPortal()
        }
        dependencies {
            classpath("org.owasp:dependency-check-gradle:12.2.2")
        }
    }
}

plugins {
    java
    jacoco
}

jacoco {
    toolVersion = "0.8.13"
}


// Dependency-Check is deliberately opt-in: regular builds retain their existing
// dependency-verification graph; the security workflow enables the scanner explicitly.
if (gradle.startParameter.projectProperties.containsKey("dependencyAudit")) {
    apply(plugin = "org.owasp.dependencycheck")

    // Configure the applied plugin through its runtime bean API. Avoid a static
    // DependencyCheckExtension reference: ordinary Gradle invocations do not load
    // the opt-in plugin onto the Kotlin DSL compilation classpath.
    fun setDependencyCheckProperty(target: Any, property: String, value: Any) {
        val setterName = "set" + property.replaceFirstChar { it.uppercase() }
        val setter = target.javaClass.methods.firstOrNull { method ->
            if (method.name != setterName || method.parameterCount != 1) {
                false
            } else {
                val parameterType = method.parameterTypes.single()
                parameterType.isAssignableFrom(value.javaClass) ||
                    (parameterType == Boolean::class.javaPrimitiveType && value is Boolean) ||
                    (parameterType == Float::class.javaPrimitiveType && value is Float)
            }
        } ?: error(
            "OWASP Dependency-Check configuration is incompatible: " +
                "${target.javaClass.name} has no compatible $setterName(${value.javaClass.name})"
        )
        setter.invoke(target, value)
    }

    val dependencyCheckExtension = extensions.getByName("dependencyCheck")
    setDependencyCheckProperty(dependencyCheckExtension, "formats", listOf("HTML", "JSON", "SARIF"))
    setDependencyCheckProperty(
        dependencyCheckExtension,
        "scanConfigurations",
        listOf("compileClasspath", "runtimeClasspath", "testCompileClasspath", "testRuntimeClasspath"),
    )
    setDependencyCheckProperty(dependencyCheckExtension, "skipTestGroups", false)
    setDependencyCheckProperty(dependencyCheckExtension, "failBuildOnCVSS", 7.0f)
    setDependencyCheckProperty(dependencyCheckExtension, "failOnError", true)
    setDependencyCheckProperty(
        dependencyCheckExtension,
        "outputDirectory",
        layout.buildDirectory.dir("reports/dependency-check").get().asFile,
    )
    setDependencyCheckProperty(
        dependencyCheckExtension,
        "suppressionFile",
        layout.projectDirectory.file("config/dependency-check-suppressions.xml").asFile.absolutePath,
    )

    // The key is optional; never place it in source control or print it in logs.
    System.getenv("NVD_API_KEY")?.takeIf(String::isNotBlank)?.let { key ->
        val nvdExtension = dependencyCheckExtension.javaClass.methods
            .firstOrNull { it.name == "getNvd" && it.parameterCount == 0 }
            ?.invoke(dependencyCheckExtension)
            ?: error("OWASP Dependency-Check configuration is incompatible: missing NVD extension")
        setDependencyCheckProperty(nvdExtension, "apiKey", key)
    }
}

group = "io.qzz.centralmacatuba.mcraft"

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
    if (gradle.startParameter.projectProperties.containsKey("dependencyGraphAudit")) {
        gradlePluginPortal()
    }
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

        // Keep vulnerable transitive dependencies from Paper/MockBukkit on patched releases.
        compileOnly("org.codehaus.plexus:plexus-utils:3.6.1") {
            because("Fixes CVE-2025-67030 in the resolved Paper compile dependency graph.")
        }
        testImplementation("org.codehaus.plexus:plexus-utils:3.6.1") {
            because("Fixes CVE-2025-67030 in the resolved Paper/MockBukkit test dependency graph.")
        }
        compileOnly("org.apache.commons:commons-lang3:3.18.0") {
            because("Fixes CVE-2025-48924 in the resolved compile dependency graph.")
        }
        testImplementation("org.apache.commons:commons-lang3:3.18.0") {
            because("Fixes CVE-2025-48924 in the resolved test dependency graph.")
        }
        compileOnly("org.apache.logging.log4j:log4j-api:2.25.5") {
            because("Fixes CVE-2026-49844 in Apache Log4j API.")
        }
        testImplementation("org.apache.logging.log4j:log4j-api:2.25.5") {
            because("Keep the resolved test dependency graph on the patched Log4j API release.")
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
    // Deterministic synthetic credential for plugin lifecycle tests; never use host secrets.
    environment("MCRAFT_TEST_BEARER_TOKEN", "synthetic-test-bearer-token")
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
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

tasks.register("verifySecurityDependencyResolution") {
    group = "verification"
    description = "Ensures known vulnerable transitive dependencies resolve to reviewed patched versions."
    doLast {
        val expected = mapOf(
            "org.codehaus.plexus:plexus-utils" to "3.6.1",
            "org.apache.commons:commons-lang3" to "3.18.0",
            "org.apache.logging.log4j:log4j-api" to "2.25.5",
        )
        val configurationsToCheck = listOf(
            configurations.compileClasspath.get(),
            configurations.testRuntimeClasspath.get(),
        )
        val foundModules = mutableSetOf<String>()
        configurationsToCheck.forEach { configuration ->
            val resolvedModules = configuration.incoming.resolutionResult.allComponents
                .mapNotNull { component ->
                    component.moduleVersion?.let { module ->
                        "${module.group}:${module.name}" to module.version
                    }
                }.groupBy({ it.first }, { it.second })

            expected.forEach { (module, version) ->
                val actual = resolvedModules[module].orEmpty().distinct()
                if (actual.isNotEmpty()) {
                    foundModules += module
                    check(actual == listOf(version)) {
                        "Expected $module to resolve only to $version in ${configuration.name}, found: $actual"
                    }
                }
            }
        }
        val missingModules = expected.keys - foundModules
        check(missingModules.isEmpty()) {
            "Expected patched dependencies were not found in any audited compile/test graph: $missingModules"
        }
    }
}

tasks.check {
    dependsOn("verifyGuavaResolution", "verifySecurityDependencyResolution", "jacocoTestReport")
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


// Resolve the exact GitHub Dependency Graph plugin version used by the pinned
// gradle/actions dependency-submission action. This makes its init-script classpath
// verifiable by the same strict SHA-256 metadata as the project's dependencies.
if (gradle.startParameter.projectProperties.containsKey("dependencyGraphAudit")) {
    val dependencyGraphPluginClasspath = configurations.create("dependencyGraphPluginClasspath")
    dependencies.add(
        dependencyGraphPluginClasspath.name,
        "org.gradle:github-dependency-graph-gradle-plugin:1.5.1",
    )
    tasks.register("resolveDependencyGraphPlugin") {
        group = "verification"
        description = "Resolves the pinned GitHub Dependency Graph plugin and its transitive artifacts."
        doLast {
            val resolvedFiles = dependencyGraphPluginClasspath.resolve()
            logger.lifecycle("Resolved GitHub Dependency Graph plugin classpath: ${resolvedFiles.size} files")
        }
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
                val pomConfiguration = configurations.detachedConfiguration()
                pomConfiguration.dependencies.addAll(pomDependencies)
                val pomFiles = pomConfiguration.resolve()
                logger.lifecycle("Resolved Maven POM metadata: ${pomFiles.size} files")
            }
        }
    }
}

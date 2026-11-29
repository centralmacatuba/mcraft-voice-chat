import org.owasp.dependencycheck.gradle.extension.DependencyCheckExtension

configure<DependencyCheckExtension> {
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
    outputDirectory = layout.buildDirectory.dir("reports/dependency-check").get().asFile.absolutePath
    suppressionFile = layout.projectDirectory.file("config/dependency-check-suppressions.xml").asFile.absolutePath

    // The key is optional; never place it in source control or print it in logs.
    System.getenv("NVD_API_KEY")?.takeIf(String::isNotBlank)?.let { nvd.apiKey = it }
}

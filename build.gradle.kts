import net.ltgt.gradle.errorprone.errorprone
import org.cyclonedx.gradle.CyclonedxDirectTask
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.w3c.dom.Element
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
    dependencies {
        constraints {
            // The version that the CycloneDX plugin brings along has a known vulnerability.
            classpath("com.google.guava:guava:33.7.2-jre")
        }
    }
}

plugins {
    jacoco
    alias(libs.plugins.cyclonedx) apply false
    alias(libs.plugins.errorprone) apply false
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.spotless)
}

allprojects {
    apply(plugin = "jacoco")

    group = "io.github.prottay-ray"

    repositories {
        mavenCentral()
    }
    configure<JacocoPluginExtension> {
        toolVersion = "0.8.16"
    }
    // The lock files let OSV-Scanner see every library, including those that others bring along.
    dependencyLocking {
        lockAllConfigurations()
    }
    tasks.register("resolveAndLockAll") {
        group = "build setup"
        description = "Writes the lock files. Run it with --write-locks after changing a dependency."
        notCompatibleWithConfigurationCache("It resolves every configuration.")
        doLast {
            configurations.filter { it.isCanBeResolved }.forEach { it.resolve() }
        }
    }
}

val javaModules =
    mapOf(
        "guardian-core" to "io.github.prottayray.guardian.core",
        "guardian-spring-boot-starter" to "io.github.prottayray.guardian.spring",
        "guardian-spring-boot-starter-test" to "io.github.prottayray.guardian.spring.test",
    )

// Everything for Maven Central, before it becomes one file.
val centralFiles = layout.buildDirectory.dir("central/files")

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "java-test-fixtures")
    apply(plugin = "checkstyle")
    apply(plugin = "pmd")
    apply(plugin = "maven-publish")
    apply(plugin = "net.ltgt.errorprone")
    apply(plugin = "org.cyclonedx.bom")

    configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(17)
        }
        withSourcesJar()
        withJavadocJar()
    }

    configure<CheckstyleExtension> {
        // Later releases need Java 21.
        toolVersion = "12.3.1"
        configDirectory = rootProject.file("config/checkstyle")
        maxWarnings = 0
    }

    configure<PmdExtension> {
        toolVersion = "7.30.0"
        isConsoleOutput = true
        ruleSets = emptyList()
        ruleSetFiles = rootProject.files("config/pmd/ruleset.xml")
        sourceSets = listOf(the<SourceSetContainer>()["main"])
    }

    val nullChecker = configurations.create("nullChecker")

    dependencies {
        nullChecker(rootProject.libs.errorprone)
        nullChecker(rootProject.libs.nullaway)
        constraints {
            // The versions that Checkstyle brings along have known vulnerabilities.
            "checkstyle"("com.google.guava:guava:33.7.2-jre")
            "checkstyle"("org.apache.commons:commons-lang3:3.21.0")
            "checkstyle"("org.codehaus.plexus:plexus-utils:3.6.1")
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing", "-Werror"))
        options.errorprone.enabled = false
    }

    val toolchains = extensions.getByType<JavaToolchainService>()
    val mainSources = the<SourceSetContainer>()["main"]
    val compileApiForJava11 =
        tasks.register<JavaCompile>("compileApiForJava11") {
            group = "verification"
            description =
                "Fails when the public API needs more than Java 11. docs/decisions.md, number 1, explains why."
            source = mainSources.java.matching { exclude("**/internal/**", "**/spring/boot/**") }
            classpath = mainSources.compileClasspath
            destinationDirectory = layout.buildDirectory.dir("classes/apiForJava11")
            options.release = 11
        }
    tasks.named("check") { dependsOn(compileApiForJava11) }

    /*
     * Compiles the code a second time, only to check it. The checker needs a newer Java than the one that the SDK is
     * built with, and this way only this check needs it.
     */
    val checkNullness =
        tasks.register<JavaCompile>("checkNullness") {
            group = "verification"
            description = "Checks that only what is marked as nullable can be null."
            source(mainSources.java)
            classpath = mainSources.compileClasspath
            destinationDirectory = temporaryDir
            javaCompiler = toolchains.compilerFor { languageVersion = JavaLanguageVersion.of(25) }
            options.release = 17
            options.annotationProcessorPath = nullChecker
            options.compilerArgs = listOf("-Xlint:none", "-Xmaxerrs", "1000")
            options.errorprone {
                enabled = true
                disableAllChecks = true
                error("NullAway", "RequireExplicitNullMarking")
                option("NullAway:OnlyNullMarked", true)
                option("NullAway:JSpecifyMode", true)
                // Spring 6 and other libraries have annotations of their own.
                option("NullAway:AcknowledgeRestrictiveAnnotations", true)
            }
        }
    tasks.named("check") { dependsOn(checkNullness) }

    tasks.withType<Javadoc>().configureEach {
        // Broken references and markup still fail. A missing comment is fine when the name says it all.
        (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:all,-missing", true)
        // Applications must not use these packages. The core has no others, and Maven Central wants a Javadoc for it too.
        if (project.name != "guardian-core") {
            exclude("**/internal/**")
            classpath += mainSources.output
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // CI also runs the tests with a newer Java than the one that compiles the code.
        providers.gradleProperty("testJavaVersion").orNull?.let { version ->
            javaLauncher = toolchains.launcherFor { languageVersion = JavaLanguageVersion.of(version) }
        }
        testLogging {
            events("failed")
            // The log of CI has to say what was wrong, and not only where.
            exceptionFormat = TestExceptionFormat.FULL
            showStackTraces = false
        }
        // It changes the classes, so only the task "coverage" turns it on.
        configure<JacocoTaskExtension> {
            isEnabled = false
        }
    }

    tasks.withType<Jar>().configureEach {
        from(rootProject.file("LICENSE")) {
            into("META-INF")
        }
        manifest {
            attributes("Implementation-Title" to project.name, "Implementation-Version" to project.version)
            // Without it, applications with Java modules would depend on the name of the file.
            attributes("Automatic-Module-Name" to javaModules.getValue(project.name))
        }
    }

    // The fixtures are for the tests of this repository.
    (components["java"] as AdhocComponentWithVariants).apply {
        listOf("testFixturesApiElements", "testFixturesRuntimeElements").forEach { name ->
            withVariantsFromConfiguration(configurations[name]) { skip() }
        }
    }

    // Says which libraries a module needs, and which ones are inside its jar.
    val bom =
        tasks.named<CyclonedxDirectTask>("cyclonedxDirectBom") {
            includeConfigs = listOf("runtimeClasspath", "bundled")
            // Different on every computer.
            includeBuildSystem = false
            includeBomSerialNumber = false
            jsonOutput = layout.buildDirectory.file("reports/bom/${project.name}-cyclonedx.json")
            xmlOutput.unsetConvention()
        }

    configure<PublishingExtension> {
        repositories {
            maven {
                name = "central"
                url = uri(centralFiles)
            }
        }
        publications.register<MavenPublication>("maven") {
            from(components["java"])
            artifact(bom.flatMap { it.jsonOutput }) {
                classifier = "cyclonedx"
                extension = "json"
                builtBy(bom)
            }
            pom {
                name = project.name
                description = provider { project.description }
                url = "https://github.com/Prottay-Ray/guardian-java-sdk"
                licenses {
                    license {
                        name = "Apache-2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                    }
                }
                developers {
                    developer {
                        id = "Prottay-Ray"
                        name = "Prottay-Ray"
                        url = "https://github.com/Prottay-Ray"
                    }
                }
                scm {
                    url = "https://github.com/Prottay-Ray/guardian-java-sdk"
                    connection = "scm:git:https://github.com/Prottay-Ray/guardian-java-sdk.git"
                    developerConnection = "scm:git:ssh://git@github.com/Prottay-Ray/guardian-java-sdk.git"
                }
            }
        }
    }

    tasks.withType<PublishToMavenRepository>().configureEach {
        dependsOn(rootProject.tasks.named("cleanCentralFiles"))
    }
}

val cleanCentralFiles =
    tasks.register<Delete>("cleanCentralFiles") {
        // Files of an earlier version must not get into the bundle.
        delete(centralFiles)
    }

val checkRelease =
    tasks.register("checkRelease") {
        description = "Fails when this version cannot be released."
        val version = project.version.toString()
        val changelog = providers.fileContents(layout.projectDirectory.file("CHANGELOG.md")).asText
        doLast {
            check(Regex("""\d+\.\d+\.\d+(-rc\.\d+)?""").matches(version)) {
                "$version cannot be released. Set the version of the release, such as -Pversion=1.0.0 or 1.0.0-rc.1"
            }
            // A candidate is there before its version has a section. .github/release_notes.py checks more.
            check("-rc." in version || "## [$version]" in changelog.get()) {
                "CHANGELOG.md has no section [$version]. Rename the section [Unreleased]"
            }
        }
    }

cleanCentralFiles { mustRunAfter(checkRelease) }

tasks.register<Zip>("centralBundle") {
    group = "publishing"
    description = "Creates the file for Maven Central, without signatures. Uploads nothing."
    dependsOn(checkRelease)
    subprojects.forEach { dependsOn("${it.path}:publishMavenPublicationToCentralRepository") }
    from(centralFiles) {
        // Maven Central writes its own.
        exclude("**/maven-metadata.xml*")
    }
    // No plugin of this build ever sees the key: .github/scripts/sign-bundle.sh signs it afterwards.
    archiveFileName = "guardian-java-sdk-${project.version}-unsigned.zip"
    destinationDirectory = layout.buildDirectory.dir("central")
}

/*
 * Only with Spring Boot 3.5. What the tests with Spring Boot 4 add is the other class for the health. JaCoCo warns about
 * classes that do not match: the jar of the core has them with other names for CEL, and the tests of the core count them.
 */
val coverage =
    tasks.register<JacocoReport>("coverage") {
        group = "verification"
        description = "Runs the tests and shows how much of the code they reach."
        subprojects.forEach { module ->
            dependsOn(module.tasks.named("test"))
            executionData(module.layout.buildDirectory.file("jacoco/test.exec"))
            val sources = module.the<SourceSetContainer>()
            sourceSets(sources["main"])
            sources.matching { it.name == "redis" }.all { sourceSets(this) }
        }
        val folder = layout.buildDirectory.dir("reports/coverage")
        reports {
            html.outputLocation = folder
            xml.required = true
            xml.outputLocation = folder.map { it.file("coverage.xml") }
        }
        val table = folder.map { it.file("coverage.md") }
        outputs.file(table)
        doLast {
            val text =
                coverageTable(
                    reports.xml.outputLocation
                        .get()
                        .asFile,
                    javaModules,
                )
            table.get().asFile.writeText(text)
            println("$text\nEvery line: ${folder.get().file("index.html").asFile}")
        }
    }

gradle.taskGraph.whenReady {
    if (hasTask(coverage.get())) {
        allTasks.filterIsInstance<Test>().forEach { test ->
            test.extensions.getByType<JacocoTaskExtension>().isEnabled = true
        }
    }
}

fun coverageTable(
    report: File,
    modules: Map<String, String>,
): String {
    val parser = DocumentBuilderFactory.newInstance()
    // The report names a DTD that is not there.
    parser.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    val root = parser.newDocumentBuilder().parse(report).documentElement

    fun children(
        parent: Element,
        name: String,
    ) = (0 until parent.childNodes.length)
        .mapNotNull { parent.childNodes.item(it) as? Element }
        .filter { it.tagName == name }

    fun reached(
        parts: List<Element>,
        type: String,
    ): String {
        val counters = parts.flatMap { children(it, "counter") }.filter { it.getAttribute("type") == type }
        val covered = counters.sumOf { it.getAttribute("covered").toInt() }
        val all = covered + counters.sumOf { it.getAttribute("missed").toInt() }
        return "%.1f%% of %d".format(Locale.ROOT, 100.0 * covered / all, all)
    }

    val packages =
        children(root, "package").groupBy { part ->
            val name = part.getAttribute("name").replace('/', '.')
            modules.entries
                .filter { name.startsWith(it.value) }
                .maxBy { it.value.length }
                .key
        }
    return (listOf("All" to listOf(root)) + modules.keys.map { it to packages.getValue(it) })
        .joinToString("\n", "| Module | Lines | Branches |\n|---|---|---|\n", "\n") { (name, parts) ->
            "| $name | ${reached(parts, "LINE")} | ${reached(parts, "BRANCH")} |"
        }
}

spotless {
    java {
        target("*/src/*/java/**/*.java")
        palantirJavaFormat("2.103.0")
        removeUnusedImports()
        formatAnnotations()
    }
    kotlinGradle {
        target("*.gradle.kts", "*/*.gradle.kts")
        ktlint()
    }
    format("misc") {
        target(
            "*.md",
            "docs/**/*.md",
            ".gitignore",
            ".gitattributes",
            ".editorconfig",
            ".github/**/*.yml",
            "*.toml",
            "gradle/*.toml",
            "config/**/*.xml",
        )
        trimTrailingWhitespace()
        endWithNewline()
    }
}

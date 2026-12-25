import org.cyclonedx.gradle.CyclonedxDirectTask
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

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
    alias(libs.plugins.cyclonedx) apply false
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.spotless)
}

allprojects {
    group = "io.github.prottay-ray"

    repositories {
        mavenCentral()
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
        "guardian-spring-boot-test" to "io.github.prottayray.guardian.spring.test",
    )

// Everything for Maven Central, before it becomes one file.
val centralFiles = layout.buildDirectory.dir("central/files")

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "java-test-fixtures")
    apply(plugin = "checkstyle")
    apply(plugin = "pmd")
    apply(plugin = "maven-publish")
    apply(plugin = "signing")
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

    dependencies {
        constraints {
            // The versions that Checkstyle brings along have known vulnerabilities.
            "checkstyle"("com.google.guava:guava:33.7.2-jre")
            "checkstyle"("org.apache.commons:commons-lang3:3.21.0")
            "checkstyle"("org.codehaus.plexus:plexus-utils:3.6.1")
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing", "-Werror"))
    }

    tasks.withType<Javadoc>().configureEach {
        // Broken references and markup still fail. A missing comment is fine when the name says it all.
        (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:all,-missing", true)
    }

    val toolchains = extensions.getByType<JavaToolchainService>()
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // CI also runs the tests with a newer Java than the one that compiles the code.
        providers.gradleProperty("testJavaVersion").orNull?.let { version ->
            javaLauncher = toolchains.launcherFor { languageVersion = JavaLanguageVersion.of(version) }
        }
        testLogging {
            events("failed")
            exceptionFormat = TestExceptionFormat.SHORT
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

    // Only a release has the key. The names of the variables are in docs/releasing.md.
    configure<SigningExtension> {
        val key = providers.environmentVariable("GUARDIAN_SIGNING_KEY").orNull
        isRequired = key != null
        if (key != null) {
            useInMemoryPgpKeys(key, providers.environmentVariable("GUARDIAN_SIGNING_PASSWORD").orNull)
            sign(the<PublishingExtension>().publications)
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
        val hasKey = providers.environmentVariable("GUARDIAN_SIGNING_KEY").map { it.isNotBlank() }.orElse(false)
        val changelog = providers.fileContents(layout.projectDirectory.file("CHANGELOG.md")).asText
        doLast {
            check(Regex("""\d+\.\d+\.\d+""").matches(version)) {
                "$version cannot be released. Set the version of the release, such as -Pversion=1.0.0"
            }
            check("## [$version]" in changelog.get()) {
                "CHANGELOG.md has no section [$version]. Rename the section [Unreleased]"
            }
            check(hasKey.get()) { "GUARDIAN_SIGNING_KEY is missing. docs/releasing.md says how to create the key" }
        }
    }

cleanCentralFiles { mustRunAfter(checkRelease) }

tasks.register<Zip>("centralBundle") {
    group = "publishing"
    description = "Creates the signed file for Maven Central. Uploads nothing."
    dependsOn(checkRelease)
    subprojects.forEach { dependsOn("${it.path}:publishMavenPublicationToCentralRepository") }
    from(centralFiles) {
        // Maven Central writes its own, and wants no checksums of signatures.
        exclude("**/maven-metadata.xml*", "**/*.asc.*")
    }
    archiveFileName = "guardian-java-sdk-${project.version}.zip"
    destinationDirectory = layout.buildDirectory.dir("central")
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

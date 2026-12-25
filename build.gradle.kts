import org.gradle.api.tasks.testing.logging.TestExceptionFormat

buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
}

plugins {
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.spotless)
}

allprojects {
    group = "io.github.prottayray"
    version = "1.0.0-SNAPSHOT"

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

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "java-test-fixtures")
    apply(plugin = "checkstyle")
    apply(plugin = "pmd")
    apply(plugin = "maven-publish")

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
        }
    }

    // The fixtures are for the tests of this repository.
    (components["java"] as AdhocComponentWithVariants).apply {
        listOf("testFixturesApiElements", "testFixturesRuntimeElements").forEach { name ->
            withVariantsFromConfiguration(configurations[name]) { skip() }
        }
    }

    configure<PublishingExtension> {
        publications.register<MavenPublication>("maven") {
            from(components["java"])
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
                    }
                }
                scm {
                    url = "https://github.com/Prottay-Ray/guardian-java-sdk"
                    connection = "scm:git:https://github.com/Prottay-Ray/guardian-java-sdk.git"
                }
            }
        }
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

import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    alias(libs.plugins.shadow)
}

description = "Configuration, expressions and flow rules of Guardian, without Spring"

// Libraries that become part of the jar. docs/decisions.md, number 2, explains why.
val bundled =
    configurations.create("bundled") {
        isCanBeConsumed = false
    }

configurations {
    compileOnly { extendsFrom(bundled) }
    testImplementation { extendsFrom(bundled) }
    // The fixtures do not need the SDK, and the tests use its classes instead of the finished jar.
    testFixturesApi { withDependencies { removeIf { it is ProjectDependency && it.name == project.name } } }
}

dependencies {
    bundled(libs.cel.compiler)
    bundled(libs.cel.runtime)

    implementation(libs.jackson.core)
    implementation(libs.nimbus.jose.jwt)
    implementation(libs.slf4j.api)
    compileOnly(libs.jspecify)

    testFixturesApi(libs.archunit)
    testFixturesCompileOnly(sourceSets.main.get().output)
    testFixturesImplementation(libs.jackson.core)
    // Runs the scripts for Redis without Redis, so that tests can decide about the time.
    testFixturesApi(project(":guardian-spring-boot-starter-test", "memoryRedis"))
    testFixturesImplementation(libs.luaj)
    testFixturesImplementation(libs.testcontainers)

    testImplementation(sourceSets.main.get().output)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.assertj)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.logback)
    testRuntimeOnly(libs.junit.launcher)
}

val shadedPackage = "io.github.prottayray.guardian.core.internal.shaded"

val shadowJar =
    tasks.named<ShadowJar>("shadowJar") {
        archiveClassifier = ""
        configurations = listOf(bundled)
        // Annotations that nothing reads at runtime.
        dependencies {
            exclude(dependency("com.google.auto.value:.*:.*"))
            exclude(dependency("com.google.errorprone:.*:.*"))
            exclude(dependency("com.google.j2objc:.*:.*"))
            exclude(dependency("org.jspecify:.*:.*"))
        }
        listOf("cel.parser", "com.google.common", "com.google.protobuf", "com.google.re2j", "com.google.thirdparty")
            .plus(listOf("dev.cel", "org.antlr"))
            .forEach { relocate(it, "$shadedPackage.$it") }
        exclude("META-INF/proguard/**", "google/**", "**/module-info.class")
        mergeServiceFiles()
    }

tasks.test {
    providers.gradleProperty("searchFlows").orNull?.let { systemProperty("guardian.searchFlows", it) }
    providers.gradleProperty("searchSeed").orNull?.let { systemProperty("guardian.searchSeed", it) }
}

tasks.jar {
    archiveClassifier = "plain"
}

shadow {
    addShadowVariantIntoJavaComponent = false
}

// Everyone who uses this module, including the starter, gets the jar with the bundled libraries.
listOf(configurations.apiElements, configurations.runtimeElements).forEach { elements ->
    elements {
        outgoing.artifacts.clear()
        outgoing.variants.clear()
        outgoing.artifact(shadowJar)
    }
}

// Not a test, because the results depend on the Java version. They go to docs/java-sdk/performance.md of guardian.
tasks.register<JavaExec>("measureMemory") {
    description = "Measures how much memory many flows need."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "io.github.prottayray.guardian.core.internal.configuration.ConfigurationMemory"
}

// Not a test either. Every measurement starts a new Java process.
tasks.register<JavaExec>("measureLoading") {
    description = "Measures what starting with many flows and refreshing them costs."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "io.github.prottayray.guardian.core.internal.configuration.LoadingCost"
}

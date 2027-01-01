plugins {
    // Downloads the Java that a check needs when the computer does not have it.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "guardian-java-sdk"

include("guardian-core", "guardian-spring-boot-starter", "guardian-spring-boot-starter-test")

description = "Protects the requests of a Spring Boot application with Guardian flows"

// The tests run with both supported versions of Spring Boot.
val boot4Test =
    sourceSets.create("boot4Test") {
        java.srcDir("src/test/java")
        resources.srcDir("src/test/resources")
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }

dependencies {
    api(project(":guardian-core"))
    implementation(libs.slf4j.api)

    // An application always has its own version of Spring Boot, so the starter does not bring one along.
    val boot3 = platform("org.springframework.boot:spring-boot-dependencies:${libs.versions.spring.boot3.get()}")
    compileOnly(boot3)
    compileOnly("org.springframework.boot:spring-boot-actuator")
    compileOnly("org.springframework.boot:spring-boot-actuator-autoconfigure")
    compileOnly("org.springframework.boot:spring-boot-autoconfigure")
    // Spring Boot 4 has other types for health than 3.5. Everything else that the starter needs is the same.
    compileOnly(libs.spring.boot4.health) { isTransitive = false }
    // The compiler reads its annotations on the types for health.
    compileOnly("com.fasterxml.jackson.core:jackson-annotations")
    // Only applications that have metrics need it.
    compileOnly("io.micrometer:micrometer-core")
    compileOnly("org.springframework:spring-web")
    // Only applications with Spring MVC have handlers that the report to guardian-server can compare.
    compileOnly("org.springframework:spring-webmvc")
    compileOnly("jakarta.servlet:jakarta.servlet-api")
    // Only applications that keep runs in Redis need it.
    compileOnly("io.lettuce:lettuce-core")
    // Only applications whose runs belong to the signed-in user need it.
    compileOnly("org.springframework.security:spring-security-core")
    compileOnly(libs.jspecify)
    annotationProcessor(boot3)
    annotationProcessor("org.springframework.boot:spring-boot-autoconfigure-processor")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    testImplementation(boot3)
    testImplementation(testFixtures(project(":guardian-core")))
    testImplementation("org.springframework.boot:spring-boot-starter-actuator")
    testImplementation("org.springframework.boot:spring-boot-starter-security")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-web")
    // Generates and compiles what a native image would contain.
    testImplementation("org.springframework:spring-core-test")
    /*
     * Applications that Guardian cannot protect. With both, Spring Boot starts a Servlet application. This one only has
     * to be there. No version for Spring Boot 3.5 is without known vulnerabilities.
     */
    testImplementation("org.springframework:spring-webflux:7.1.1") { isTransitive = false }
    testImplementation("io.lettuce:lettuce-core")
    testImplementation(libs.micrometer.prometheus)
    // Old enough to break CEL, if it were not part of guardian-core under other package names.
    testImplementation(libs.protobuf.old)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    constraints {
        // Spring Boot 3.5 gets no more free updates, and the versions it chose have known vulnerabilities. These are the
        // ones that docs/reference/compatibility.md of guardian tells users to take, so change both together.
        compileOnly("com.fasterxml.jackson.core:jackson-core:2.21.10")
        testImplementation("com.fasterxml.jackson.core:jackson-databind:2.21.10")
        for (library in listOf("netty-codec:4.1.142.Final", "netty-handler:4.1.142.Final")) {
            compileOnly("io.netty:$library")
            testImplementation("io.netty:$library")
        }
        // The closest to its own 3.7, which has no version without known vulnerabilities.
        compileOnly("io.projectreactor:reactor-core:3.8.10")
        testImplementation("io.projectreactor:reactor-core:3.8.10")
        testImplementation("org.apache.logging.log4j:log4j-api:2.26.1")
        for (library in listOf("tomcat-embed-core", "tomcat-embed-el", "tomcat-embed-websocket")) {
            testImplementation("org.apache.tomcat.embed:$library:10.1.63")
        }
    }

    val boot4 = platform("org.springframework.boot:spring-boot-dependencies:${libs.versions.spring.boot4.get()}")
    "boot4TestImplementation"(boot4)
    "boot4TestImplementation"(project(":guardian-core"))
    "boot4TestImplementation"(testFixtures(project(":guardian-core")))
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-actuator")
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-security")
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-test")
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "boot4TestImplementation"("org.springframework:spring-core-test")
    "boot4TestImplementation"("org.springframework:spring-webflux")
    "boot4TestImplementation"("io.lettuce:lettuce-core")
    "boot4TestImplementation"(libs.micrometer.prometheus)
    "boot4TestImplementation"(libs.protobuf.old)
    "boot4TestRuntimeOnly"("org.junit.platform:junit-platform-launcher")
}

val boot4TestTask =
    tasks.register<Test>("boot4Test") {
        group = "verification"
        description = "Runs the tests with Spring Boot 4."
        testClassesDirs = boot4Test.output.classesDirs
        classpath = boot4Test.runtimeClasspath
    }

// Not a test, because the results depend on the computer. They go to docs/java-sdk/performance.md of guardian.
tasks.register<JavaExec>("measureRequests") {
    description = "Measures how long Guardian takes for a request. Needs Docker."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "io.github.prottayray.guardian.spring.measurement.RequestCost"
}

// Compares an application with and without Guardian over real connections. Results go to docs/java-sdk/performance.md of guardian.
tasks.register<JavaExec>("measureLoad") {
    description = "Measures what Guardian costs an application under load. Needs Docker."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "io.github.prottayray.guardian.spring.measurement.LoadCost"
}

// Hours in minutes: changes flows all the time and breaks everything that Guardian needs, and looks for leaks.
tasks.register<JavaExec>("measureEndurance") {
    description = "Shows whether memory, threads, connections and files stay level. Needs Docker."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "io.github.prottayray.guardian.spring.measurement.Endurance"
}

tasks.check {
    dependsOn(boot4TestTask)
}

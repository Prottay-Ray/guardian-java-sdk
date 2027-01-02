description = "Tests applications that use Guardian, without guardian-server and without Redis"

/*
 * Redis in memory. The tests of the core use it too, and must not get anything else of this module: the rest has an effect
 * on every Spring test that has it on its classpath.
 */
val redis = sourceSets.create("redis")

// The tests run with both supported versions of Spring Boot.
val boot4Test =
    sourceSets.create("boot4Test") {
        // Together with src/boot4Test, which has what only exists in this version.
        java.srcDir("src/test/java")
        resources.srcDir("src/test/resources")
        compileClasspath += sourceSets.main.get().output + redis.output
        runtimeClasspath += sourceSets.main.get().output + redis.output
    }

sourceSets.test {
    java.srcDir("src/boot3Test/java")
}

dependencies {
    api(project(":guardian-spring-boot-starter"))
    // Runs the scripts for Redis. Only this module brings it along, so no real application has it.
    implementation(libs.luaj)

    "redisCompileOnly"(project(":guardian-core"))
    "redisCompileOnly"(libs.jspecify)
    "redisImplementation"(libs.luaj)
    compileOnly(redis.output)
    testImplementation(redis.output)

    // The tests of an application always have their own versions, usually from spring-boot-starter-test.
    val boot3 = platform("org.springframework.boot:spring-boot-dependencies:${libs.versions.spring.boot3.get()}")
    compileOnly(boot3)
    compileOnly("jakarta.servlet:jakarta.servlet-api")
    compileOnly("org.assertj:assertj-core")
    compileOnly("org.springframework.boot:spring-boot-autoconfigure")
    compileOnly("org.springframework:spring-test")
    compileOnly("org.springframework:spring-web")
    compileOnly(libs.jspecify)

    testImplementation(boot3)
    testImplementation(testFixtures(project(":guardian-core")))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-web")
    testImplementation("io.lettuce:lettuce-core")
    testImplementation(libs.jspecify)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    constraints {
        // Spring Boot 3.5 gets no more free updates, and the versions it chose have known vulnerabilities. These are the
        // ones that docs/reference/compatibility.md of guardian tells users to take, so change both together.
        compileOnly("com.fasterxml.jackson.core:jackson-core:2.21.10")
        testImplementation("com.fasterxml.jackson.core:jackson-databind:2.21.10")
        for (library in listOf("netty-codec:4.1.142.Final", "netty-handler:4.1.142.Final")) {
            testImplementation("io.netty:$library")
        }
        // The closest to its own 3.7, which has no version without known vulnerabilities.
        testImplementation("io.projectreactor:reactor-core:3.8.10")
        testImplementation("org.apache.logging.log4j:log4j-api:2.26.1")
        for (library in listOf("tomcat-embed-core", "tomcat-embed-el", "tomcat-embed-websocket")) {
            testImplementation("org.apache.tomcat.embed:$library:10.1.63")
        }
    }

    val boot4 = platform("org.springframework.boot:spring-boot-dependencies:${libs.versions.spring.boot4.get()}")
    "boot4TestImplementation"(boot4)
    "boot4TestImplementation"(project(":guardian-spring-boot-starter"))
    "boot4TestImplementation"(testFixtures(project(":guardian-core")))
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-test")
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "boot4TestImplementation"("org.springframework.boot:spring-boot-starter-webmvc-test")
    "boot4TestImplementation"("io.lettuce:lettuce-core")
    "boot4TestImplementation"(libs.jspecify)
    "boot4TestRuntimeOnly"(libs.luaj)
    "boot4TestRuntimeOnly"("org.junit.platform:junit-platform-launcher")
}

val redisJar =
    tasks.register<Jar>("redisJar") {
        archiveClassifier = "redis"
        from(redis.output)
    }

configurations.consumable("memoryRedis") {
    outgoing.artifact(redisJar)
}

tasks.jar {
    from(redis.output)
}

tasks.named<Jar>("sourcesJar") {
    from(redis.allSource)
}

tasks.named<JavaCompile>("checkNullness") {
    source(redis.java)
    classpath += redis.compileClasspath
}

pmd {
    sourceSets = listOf(project.sourceSets.main.get(), redis)
}

val boot4TestTask =
    tasks.register<Test>("boot4Test") {
        group = "verification"
        description = "Runs the tests with Spring Boot 4."
        testClassesDirs = boot4Test.output.classesDirs
        classpath = boot4Test.runtimeClasspath
    }

// The shared examples belong to the starter, and also have to be true for this module.
tasks.withType<Test>().configureEach {
    val examples = rootProject.file("guardian-spring-boot-starter/src/test/resources/flow-examples.json")
    inputs.file(examples).withPathSensitivity(PathSensitivity.NONE)
    systemProperty("guardian.flowExamples", examples.path)
    // DocumentExamplesTest compiles their examples.
    inputs.file(rootProject.file("README.md")).withPathSensitivity(PathSensitivity.RELATIVE)
    val guardian = providers.environmentVariable("GUARDIAN_SOURCE")
    inputs.property("guardianSource", guardian).optional(true)
    guardian.orNull?.let { source ->
        inputs
            .files(
                "$source/README.md",
                fileTree("$source/docs") { include("**/*.md") },
            ).withPathSensitivity(PathSensitivity.RELATIVE)
    }
}

tasks.check {
    dependsOn(boot4TestTask)
}

package io.github.prottayray.guardian.spring.boot;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.jayway.jsonpath.JsonPath;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.prottayray.guardian.fixture.PublicApi;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.annotation.Testable;

class ArchitectureTest {

    private static final String ROOT = "io.github.prottayray.guardian.spring";

    @Test
    void whenPublicApiChanges_thenItIsOnPurpose() {
        PublicApi.requireUnchanged("guardian-spring-boot-starter", ROOT);
    }

    @Test
    void whenPropertyChanges_thenItIsOnPurpose() throws IOException {
        // Many libraries have such a file.
        List<Map<String, Object>> properties = new ArrayList<>();
        for (URL file : Collections.list(
                getClass().getClassLoader().getResources("META-INF/spring-configuration-metadata.json"))) {
            try (InputStream metadata = file.openStream()) {
                properties.addAll(JsonPath.read(metadata, "$.properties[?(@.name =~ /guardian\\..*/)]"));
            }
        }

        String actual = properties.stream()
                .map(property -> property.get("name") + " : " + property.get("type")
                        + (property.containsKey("defaultValue") ? " = " + property.get("defaultValue") : "") + "\n")
                .distinct()
                .sorted()
                .collect(Collectors.joining());

        PublicApi.requireUnchangedFile("guardian-spring-boot-starter", "properties.txt", actual);
    }

    @Test
    void whenStarterIsUsed_thenItDoesNotTouchBundledLibraries() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAPackage("..internal.shaded..")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages(ROOT));
    }

    @Test
    void whenApplicationHasNoLettuce_thenOnlyClassesForRedisNeedIt() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.redis..")
                .and()
                .doNotHaveSimpleName("RedisFactory")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("io.lettuce..")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages(ROOT));
    }

    @Test
    void whenApplicationHasNoSpringSecurity_thenOnlyClassesForSignedInUsersNeedIt() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.security..")
                .and()
                .doNotHaveSimpleName("SecurityFactory")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("org.springframework.security..")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages(ROOT));
    }

    @Test
    void whenApplicationHasNoMicrometer_thenOnlyClassesForMetricsNeedIt() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.metrics..")
                .and()
                .doNotHaveSimpleName("MetricsConfiguration")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("io.micrometer..")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages(ROOT));
    }

    @Test
    void whenApplicationHasNoSpringMvc_thenOnlyTheSearchForHandlersNeedsIt() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.handlers..")
                .and()
                .doNotHaveSimpleName("ReportConfiguration")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("org.springframework.web.servlet..")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages(ROOT));
    }

    @Test
    void whenTestIsWritten_thenItsNameStatesConditionAndOutcome() {
        methods()
                .that()
                .areMetaAnnotatedWith(Testable.class)
                .should()
                .haveNameMatching("when[A-Z][a-zA-Z0-9]*_then[A-Z][a-zA-Z0-9]*")
                .check(new ClassFileImporter().importPackages(ROOT));
    }
}

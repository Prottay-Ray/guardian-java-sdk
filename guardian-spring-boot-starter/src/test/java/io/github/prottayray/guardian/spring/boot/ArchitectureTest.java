package io.github.prottayray.guardian.spring.boot;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.prottayray.guardian.fixture.PublicApi;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.annotation.Testable;

class ArchitectureTest {

    private static final String ROOT = "io.github.prottayray.guardian.spring";

    @Test
    void whenPublicApiChanges_thenItIsOnPurpose() {
        PublicApi.requireUnchanged("guardian-spring-boot-starter", ROOT);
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
    void whenTestIsWritten_thenItsNameStatesConditionAndOutcome() {
        methods()
                .that()
                .areMetaAnnotatedWith(Testable.class)
                .should()
                .haveNameMatching("when[A-Z][a-zA-Z0-9]*_then[A-Z][a-zA-Z0-9]*")
                .check(new ClassFileImporter().importPackages(ROOT));
    }
}

package io.github.prottayray.guardian.core.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.prottayray.guardian.fixture.PublicApi;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.annotation.Testable;

class ArchitectureTest {

    private static final String ROOT = "io.github.prottayray.guardian.core";
    private static final JavaClasses PRODUCTION_CODE = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(ROOT);

    @Test
    void whenPublicApiChanges_thenItIsOnPurpose() {
        PublicApi.requireUnchanged("guardian-core", ROOT);
    }

    @Test
    void whenCoreIsUsed_thenItNeedsNoFramework() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework..", "jakarta..", "javax.servlet..")
                .check(PRODUCTION_CODE);
    }

    @Test
    void whenLibraryIsUsed_thenOnlyOnePackageKnowsIt() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.expression..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("dev.cel..", "com.google..")
                .check(PRODUCTION_CODE);
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.json..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("com.fasterxml..")
                .check(PRODUCTION_CODE);
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.seal..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("com.nimbusds..")
                .check(PRODUCTION_CODE);
    }

    // Another store or another way to keep runs with the client must not change the rules.
    @Test
    void whenRulesAreChecked_thenTheyDoNotKnowWhereRunsAre() {
        noClasses()
                .that()
                .resideInAnyPackage("..internal.run..", "..internal.configuration..", "..internal.saved..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..internal.redis..", "..internal.cookie..")
                .check(PRODUCTION_CODE);
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.redis..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("..internal.redis..")
                .check(PRODUCTION_CODE);
    }

    // Everything that Guardian does at one moment has to use the same time, and tests have to choose it.
    @Test
    void whenTimeIsNeeded_thenItComesFromTheClockOfTheApplication() {
        noClasses()
                .should()
                .callMethod(Instant.class, "now")
                .orShould()
                .callMethod(System.class, "currentTimeMillis")
                .orShould()
                .callMethod(Clock.class, "systemUTC")
                .check(PRODUCTION_CODE);
    }

    // Only the pauses between refreshes can use numbers that somebody could guess.
    @Test
    void whenSomethingIsRandom_thenItComesFromSecureSource() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..internal.configuration..")
                .should()
                .dependOnClassesThat()
                .haveNameMatching("java\\.util\\.(Random|SplittableRandom|concurrent\\.ThreadLocalRandom|random\\..*)")
                .orShould()
                .callMethod(Math.class, "random")
                .check(PRODUCTION_CODE);
    }

    @Test
    void whenPackagesDependOnEachOther_thenThereIsNoCircle() {
        slices().matching(ROOT + ".internal.(*)..").should().beFreeOfCycles().check(PRODUCTION_CODE);
    }

    @Test
    void whenTestIsWritten_thenItsNameStatesConditionAndOutcome() {
        methods()
                .that()
                .areMetaAnnotatedWith(Testable.class)
                .should()
                .haveNameMatching("when[A-Z][a-zA-Z0-9]*_then[A-Z][a-zA-Z0-9]*")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.OnlyIncludeTests())
                        .importPackages(ROOT));
    }
}

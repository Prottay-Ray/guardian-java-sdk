package io.github.prottayray.guardian.spring.test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.prottayray.guardian.fixture.PublicApi;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.annotation.Testable;

class ArchitectureTest {

    private static final String ROOT = "io.github.prottayray.guardian.spring.test";

    @Test
    void whenPublicApiChanges_thenItIsOnPurpose() {
        PublicApi.requireUnchanged("guardian-spring-boot-starter-test", ROOT);
    }

    @Test
    void whenRealApplicationStarts_thenOnlyTestsKnowThisModule() {
        noClasses()
                .that()
                .resideOutsideOfPackages(ROOT + "..", "io.github.prottayray.guardian.fixture..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(ROOT + "..")
                .check(new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages("io.github.prottayray.guardian"));
        // Spring Boot reads this list in every application.
        assertThat(getClass()
                        .getResource("/META-INF/spring/"
                                + "org.springframework.boot.autoconfigure.AutoConfiguration.imports"))
                .asString()
                .doesNotContain("guardian-spring-boot-starter-test");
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

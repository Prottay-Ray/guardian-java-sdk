package io.github.prottayray.guardian.fixture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Describes everything that an application can use, so that a test notices when it changes. */
public final class PublicApi {

    private PublicApi() {}

    /**
     * Compares the public classes of a package with the file {@code api/<module>.api}.
     *
     * @throws AssertionError when they differ
     */
    public static void requireUnchanged(String module, String rootPackage) {
        String actual = describe(new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .withImportOption(location -> !location.contains("testFixtures"))
                .importPackages(rootPackage));
        requireUnchangedFile(module, module + ".api", actual);
    }

    /**
     * Compares a text with a file in {@code api}.
     *
     * @throws AssertionError when they differ
     */
    public static void requireUnchangedFile(String module, String name, String actual) {
        Path expectedFile = Path.of("api", name);
        try {
            if (!Files.readString(expectedFile).equals(actual)) {
                Path actualFile = Files.writeString(
                        Files.createDirectories(Path.of("build", "api")).resolve(name), actual);
                throw new AssertionError("The public API of " + module + " changed. If you want this, copy " + module
                        + "/" + actualFile + " to " + module + "/" + expectedFile);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String describe(JavaClasses classes) {
        return classes.stream()
                .filter(PublicApi::isPublic)
                .sorted((left, right) -> left.getName().compareTo(right.getName()))
                .map(PublicApi::describe)
                .collect(Collectors.joining());
    }

    private static String describe(JavaClass type) {
        String members = type.getMembers().stream()
                .filter(member -> isAccessible(member.getModifiers()))
                .map(PublicApi::describe)
                .sorted()
                .map(member -> "    " + member + "\n")
                .collect(Collectors.joining());
        String parents = Stream.concat(type.getRawSuperclass().stream(), type.getRawInterfaces().stream())
                .map(JavaClass::getName)
                .filter(name -> !name.equals("java.lang.Object"))
                .sorted()
                .collect(Collectors.joining(", "));
        return modifiers(type.getModifiers()) + type.getName() + (parents.isEmpty() ? "" : " : " + parents) + "\n"
                + members;
    }

    private static String describe(JavaMember member) {
        return modifiers(member.getModifiers()) + member.getDescription().replaceFirst("^\\w+ ", "") + " : "
                + (member instanceof JavaField field
                        ? field.getType().getName()
                        : ((JavaCodeUnit) member).getReturnType().getName());
    }

    private static boolean isPublic(JavaClass type) {
        return !type.getPackageName().contains(".internal")
                && isAccessible(type.getModifiers())
                && type.getEnclosingClass().map(PublicApi::isPublic).orElse(true);
    }

    private static boolean isAccessible(Set<JavaModifier> modifiers) {
        return (modifiers.contains(JavaModifier.PUBLIC) || modifiers.contains(JavaModifier.PROTECTED))
                && !modifiers.contains(JavaModifier.SYNTHETIC);
    }

    private static String modifiers(Set<JavaModifier> modifiers) {
        return modifiers.stream()
                .map(modifier -> modifier.name().toLowerCase(Locale.ROOT) + " ")
                .sorted()
                .collect(Collectors.joining());
    }
}

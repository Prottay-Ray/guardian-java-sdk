package io.github.prottayray.guardian.fixture;

import java.util.stream.Stream;

// What a mistake in Guardian causes, or a library in a version that does not fit.
public final class DefectKinds {

    private DefectKinds() {}

    public static Stream<Runnable> all() {
        return Stream.of(
                () -> {
                    throw new IllegalStateException("This is a defect");
                },
                () -> {
                    throw new NoSuchMethodError("This is a defect");
                },
                () -> {
                    throw new StackOverflowError("This is a defect");
                });
    }
}

package io.github.prottayray.guardian.core.internal.run;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Who sent a request, as far as the application says so. Belongs to one request. */
public final class Caller {

    private final @Nullable Source source;
    private @Nullable Owner owner;

    private Caller(@Nullable Source source) {
        this.source = source;
    }

    /** For an application that does not say who its users are. Runs then belong to nobody. */
    public static Caller notAsked() {
        return new Caller(null);
    }

    /** The application is only asked when the request belongs to a flow. */
    public static Caller from(Source source) {
        return new Caller(source);
    }

    /** Whether the application says who its users are. */
    boolean isAsked() {
        return source != null;
    }

    /** Asks the application. Until then, the request comes from nobody. */
    void identify() throws UnknownCallerException {
        if (source != null && owner == null) {
            owner = source.name()
                    .filter(name -> !name.isBlank())
                    .map(Owner::named)
                    .orElse(null);
        }
    }

    /** The signed-in user, or null. */
    @Nullable Owner owner() {
        return owner;
    }

    /** Finds the name of the user. */
    @FunctionalInterface
    public interface Source {

        /** Empty when nobody is signed in. */
        Optional<String> name() throws UnknownCallerException;
    }
}

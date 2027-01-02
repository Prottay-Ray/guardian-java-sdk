package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.UnknownCallerException;
import io.github.prottayray.guardian.spring.RunOwnerProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

// provider is null when the application does not say who its users are.
public final class Callers {

    private final @Nullable RunOwnerProvider provider;

    public Callers(@Nullable RunOwnerProvider provider) {
        this.provider = provider;
    }

    Caller of(HttpServletRequest request) {
        return provider == null ? Caller.notAsked() : Caller.from(() -> ask(provider, request));
    }

    // Without the message and the cause, because they can contain the name of the user.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException", "PMD.PreserveStackTrace"})
    private static Optional<String> ask(RunOwnerProvider provider, HttpServletRequest request)
            throws UnknownCallerException {
        Optional<String> owner;
        try {
            owner = provider.ownerOf(request);
        } catch (RuntimeException | LinkageError | StackOverflowError exception) {
            StackTraceElement[] trace = exception.getStackTrace();
            throw new UnknownCallerException(describe(provider) + " failed with "
                    + exception.getClass().getName() + (trace.length == 0 ? "" : " at " + trace[0]));
        }
        if (owner == null) {
            throw new UnknownCallerException(
                    describe(provider) + " returned null. Return Optional.empty() when nobody is signed in");
        }
        return owner;
    }

    private static String describe(RunOwnerProvider provider) {
        return "the RunOwnerProvider " + provider.getClass().getName();
    }
}

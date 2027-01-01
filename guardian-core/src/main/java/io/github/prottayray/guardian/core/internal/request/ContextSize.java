package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.run.Run;
import java.util.Map;
import java.util.stream.Collectors;

// maxServerSide is the largest context with server-side storage, in bytes of JSON.
public final class ContextSize {

    private final RunCookies cookies;
    private final int maxServerSide;

    public ContextSize(RunCookies cookies, int maxServerSide) {
        this.cookies = cookies;
        this.maxServerSide = maxServerSide;
    }

    // The message of the exception has everything that helps to find the reason, except the values.
    public void requireFits(long flowId, Run run, String stage) {
        if (run.isServerSide()) {
            int size = JsonWriter.write(run.context()).length;
            if (size > maxServerSide) {
                throw tooLarge(
                        "The context is too large for server-side storage after " + stage + ". It has " + size
                                + " bytes, and " + maxServerSide + " is the maximum",
                        run);
            }
            return;
        }
        int size = cookies.sizeOf(flowId, run);
        if (size > RunCookies.MAX_SIZE) {
            throw tooLarge(
                    "The context does not fit in the cookie after " + stage + ". It would have " + size
                            + " characters, and " + RunCookies.MAX_SIZE + " is the maximum",
                    run);
        }
    }

    private static IllegalArgumentException tooLarge(String problem, Run run) {
        Map<String, Integer> sizes = run.context().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> JsonWriter.write(entry.getValue()).length));
        return new IllegalArgumentException(problem + ". These keys are kept, with their size in bytes: " + sizes
                + ". Shorten the list of keys that the stage keeps, or store an ID instead of the data");
    }
}

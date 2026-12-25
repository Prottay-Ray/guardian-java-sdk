package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.run.Run;
import java.util.Map;
import java.util.stream.Collectors;

/** Makes sure that a run fits in its cookie. */
final class ContextSize {

    private ContextSize() {}

    /**
     * Fails when the cookie would be too large.
     *
     * @param stage name of the stage, for the message
     * @throws IllegalArgumentException with everything that helps to find the reason, except the values
     */
    static void requireFits(RunCookies cookies, long flowId, Run run, String stage) {
        int size = cookies.sizeOf(flowId, run);
        if (size > RunCookies.MAX_SIZE) {
            Map<String, Integer> sizes = run.context().entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, entry -> JsonWriter.write(entry.getValue()).length));
            throw new IllegalArgumentException("The context does not fit in the cookie after " + stage
                    + ". It would have " + size + " characters, and " + RunCookies.MAX_SIZE + " is the maximum. These"
                    + " keys are kept, with their size in bytes: " + sizes + ". Shorten the list of keys that the stage"
                    + " keeps, or store an ID instead of the data");
        }
    }
}

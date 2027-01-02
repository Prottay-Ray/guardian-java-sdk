package io.github.prottayray.guardian.core.internal.cookie;

import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/*
 * Reads what it knows when the first flow needs it. The client chooses the cookies and headers, so a failure has to
 * count for the flow that needs them. Before the flows are asked, the request would pass unchecked. Only one thread at
 * a time may use it.
 */
public final class RequestCookies {

    private final Supplier<Map<String, String>> cookieSource;
    private final LongSupplier sizeSource;
    private @Nullable Map<String, String> guardianCookies;
    private long headersSize;
    private @Nullable Throwable failure;

    private RequestCookies(Supplier<Map<String, String>> cookieSource, LongSupplier sizeSource) {
        this.cookieSource = cookieSource;
        this.sizeSource = sizeSource;
    }

    public RequestCookies(Map<String, String> guardianCookies, long headersSize) {
        this(() -> guardianCookies, () -> headersSize);
    }

    public static RequestCookies readWhenNeeded(
            Supplier<Map<String, String>> guardianCookies, LongSupplier headersSize) {
        return new RequestCookies(guardianCookies, headersSize);
    }

    Map<String, String> guardianCookies() {
        return read();
    }

    // Counts the characters of the request line and of all headers, including all cookies.
    long headersSize() {
        read();
        return headersSize;
    }

    /*
     * Both at once, because the size is only needed after the handler. Then it is too late to block the request, and
     * the server may already use it for another one.
     */
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private Map<String, String> read() {
        if (failure != null) {
            throw new IllegalStateException("The cookies and headers of this request could not be read", failure);
        }
        if (guardianCookies == null) {
            try {
                headersSize = sizeSource.getAsLong();
                guardianCookies = cookieSource.get();
            } catch (RuntimeException | LinkageError | StackOverflowError defect) {
                // The next flow must not get another answer, for example when a server only fails the first time.
                failure = defect;
                throw defect;
            }
        }
        return guardianCookies;
    }
}

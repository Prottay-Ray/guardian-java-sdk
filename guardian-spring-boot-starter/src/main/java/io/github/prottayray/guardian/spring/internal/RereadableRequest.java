package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException.Problem;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;

/** Lets expressions read the body and the parameters before the application does, which still gets all of them. */
class RereadableRequest extends HttpServletRequestWrapper {

    private final int bodyLimit;
    private @Nullable KeptBody body;
    private @Nullable Map<String, String[]> parameters;
    private @Nullable IllegalStateException parameterFailure;
    private @Nullable ServletInputStream stream;
    private @Nullable BufferedReader reader;
    private long nanosecondsOfReading;

    RereadableRequest(HttpServletRequest request, int bodyLimit) {
        super(request);
        this.bodyLimit = bodyLimit;
    }

    /**
     * Reads the body for an expression.
     *
     * @throws UnreadableValueException when it is too large, or when the connection breaks
     */
    final byte[] readBody() {
        if (getContentLengthLong() > bodyLimit) {
            throw new UnreadableValueException(Problem.TOO_LARGE);
        }
        KeptBody kept = keepBody();
        if (kept.failure() != null) {
            throw new UnreadableValueException(Problem.INVALID, kept.failure());
        }
        if (kept.start().length > bodyLimit) {
            throw new UnreadableValueException(Problem.TOO_LARGE);
        }
        return kept.start().clone();
    }

    private KeptBody keepBody() {
        if (body == null) {
            long begin = System.nanoTime();
            try {
                body = KeptBody.read(super.getInputStream(), bodyLimit);
            } catch (IOException exception) {
                body = new KeptBody(new byte[0], exception);
            }
            nanosecondsOfReading = System.nanoTime() - begin;
        }
        return body;
    }

    /**
     * Reads the parameters for an expression. A server would use up the body of a form for them, and then a handler that
     * checks a signature over the body would find nothing.
     */
    final Map<String, String[]> readParameters(boolean isForm) {
        long length = getContentLengthLong();
        if (isForm
                && parameters == null
                && HttpMethod.POST.name().equals(getMethod())
                && length > 0
                && length <= bodyLimit) {
            KeptBody kept = keepBody();
            // Nothing is left when a filter has asked for a parameter before. Then the server knows all of them.
            if (kept.start().length > 0 && kept.failure() == null) {
                parameters = FormFields.addTo(
                        super.getParameterMap(),
                        getQueryString(),
                        new String(kept.start(), StandardCharsets.ISO_8859_1),
                        charset());
            }
        }
        return getParameterMap();
    }

    private Charset charset() {
        String encoding = getCharacterEncoding();
        return encoding == null ? StandardCharsets.ISO_8859_1 : Charset.forName(encoding);
    }

    // Tomcat 11 only fails for the first one who asks, and the application has to hear of it too.
    @Override
    public Map<String, String[]> getParameterMap() {
        if (parameterFailure != null) {
            throw parameterFailure;
        }
        if (parameters != null) {
            return parameters;
        }
        try {
            return super.getParameterMap();
        } catch (IllegalStateException exception) {
            parameterFailure = exception;
            throw exception;
        }
    }

    @Override
    public @Nullable String getParameter(String name) {
        String[] values = getParameterValues(name);
        return values == null ? null : values[0];
    }

    @Override
    public String @Nullable [] getParameterValues(String name) {
        return getParameterMap().get(name);
    }

    @Override
    public Enumeration<String> getParameterNames() {
        return Collections.enumeration(getParameterMap().keySet());
    }

    /** How long the client took to send the body. The application would have waited for it too. */
    final long nanosecondsOfReading() {
        return nanosecondsOfReading;
    }

    /** Whether the application has to get this request instead of the original one. */
    final boolean isNeeded() {
        return body != null || parameterFailure != null;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        if (body == null) {
            return super.getInputStream();
        }
        if (stream == null) {
            stream = new ReplayedBody(body.replay(super.getInputStream()));
        }
        return stream;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        if (body == null) {
            return super.getReader();
        }
        if (reader == null) {
            reader = new BufferedReader(new InputStreamReader(getInputStream(), charset()));
        }
        return reader;
    }
}

package io.github.prottayray.guardian.spring.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatException;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletRequest;

class RereadableRequestTest {

    private static final int LIMIT = 100;

    static Stream<Throwable> defects() {
        return Stream.of(new IllegalStateException(), new NoSuchMethodError(), new StackOverflowError());
    }

    // Otherwise the handler would get a body without its beginning.
    @ParameterizedTest
    @MethodSource("defects")
    void whenReadingBodyFailsInTheMiddle_thenGuardianHasNoneAndApplicationGetsAllOfIt(Throwable defect)
            throws IOException {
        RereadableRequest request = new RereadableRequest(requestWith(new FailingOnce("whole body", defect)), LIMIT);

        for (int i = 0; i < 2; i++) {
            assertThatExceptionOfType(UnreadableValueException.class).isThrownBy(request::readBody);
        }

        assertThat(request.isNeeded()).isTrue();
        assertThat(request.getInputStream().readAllBytes()).asString().isEqualTo("whole body");
    }

    @Test
    void whenConnectionBreaksInTheMiddle_thenGuardianHasNoBodyAndListenerOfTheApplicationLearnsIt() throws IOException {
        IOException broken = new IOException("Connection reset");
        RereadableRequest request = new RereadableRequest(requestWith(new FailingOnce("whole body", broken)), LIMIT);

        assertThatExceptionOfType(UnreadableValueException.class).isThrownBy(request::readBody);

        ServletInputStream body = request.getInputStream();
        ReadingListener listener = new ReadingListener(body);
        body.setReadListener(listener);
        assertThat(listener.received).asString().isEqualTo("whole");
        assertThat(listener.failure).isSameAs(broken);
        assertThat(listener.isComplete).isFalse();
    }

    @Test
    void whenServerCannotGiveTheBody_thenGuardianHasNoneAndApplicationLearnsIt() {
        IOException broken = new IOException("Connection reset");
        RereadableRequest request = new RereadableRequest(
                new HttpServletRequestWrapper(new MockHttpServletRequest()) {

                    @Override
                    public ServletInputStream getInputStream() throws IOException {
                        throw broken;
                    }
                },
                LIMIT);

        assertThatExceptionOfType(UnreadableValueException.class).isThrownBy(request::readBody);

        assertThatException().isThrownBy(request::getInputStream).isSameAs(broken);
    }

    // The client chooses this name, and the server would not give the body a second time.
    @Test
    void whenEncodingOfFormIsUnknown_thenGuardianAndApplicationStillGetItsFields() {
        for (String encoding : List.of("no-such-encoding", "not a name!")) {
            MockHttpServletRequest original = new MockHttpServletRequest("POST", "/payments");
            original.setCharacterEncoding(encoding);
            original.setContent("id=7".getBytes(StandardCharsets.US_ASCII));
            RereadableRequest request = new RereadableRequest(original, LIMIT);

            assertThat(request.readParameters(true)).containsOnlyKeys("id");

            assertThat(request.getParameter("id")).isEqualTo("7");
            assertThat(Collections.list(request.getParameterNames())).containsExactly("id");
        }
    }

    private static MockHttpServletRequest requestWith(ServletInputStream body) {
        return new MockHttpServletRequest() {

            @Override
            public ServletInputStream getInputStream() {
                return body;
            }
        };
    }

    private static final class ReadingListener implements ReadListener {

        private final ServletInputStream body;
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private Throwable failure;
        private boolean isComplete;

        ReadingListener(ServletInputStream body) {
            this.body = body;
        }

        @Override
        public void onDataAvailable() throws IOException {
            int next = body.read();
            if (next >= 0) {
                received.write(next);
            }
        }

        @Override
        public void onAllDataRead() {
            isComplete = true;
        }

        @Override
        public void onError(Throwable problem) {
            failure = problem;
        }
    }

    private static final class FailingOnce extends ServletInputStream {

        private final InputStream body;
        private final Throwable defect;
        private int reads;

        FailingOnce(String body, Throwable defect) {
            super();
            this.body = new ByteArrayInputStream(body.getBytes(StandardCharsets.US_ASCII));
            this.defect = defect;
        }

        @Override
        public int read() throws IOException {
            return body.read();
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            reads++;
            if (reads == 2 && defect instanceof Error error) {
                throw error;
            }
            if (reads == 2 && defect instanceof IOException broken) {
                throw broken;
            }
            if (reads == 2) {
                throw (RuntimeException) defect;
            }
            return body.read(target, offset, Math.min(length, 5));
        }

        @Override
        public boolean isFinished() {
            return false;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException();
        }
    }
}

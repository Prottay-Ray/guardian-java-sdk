package io.github.prottayray.guardian.spring.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
        RereadableRequest request = new RereadableRequest(
                new MockHttpServletRequest() {

                    private final ServletInputStream body = new FailingOnce("whole body", defect);

                    @Override
                    public ServletInputStream getInputStream() {
                        return body;
                    }
                },
                LIMIT);

        for (int i = 0; i < 2; i++) {
            assertThatExceptionOfType(UnreadableValueException.class).isThrownBy(request::readBody);
        }

        assertThat(request.isNeeded()).isTrue();
        assertThat(request.getInputStream().readAllBytes()).asString().isEqualTo("whole body");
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

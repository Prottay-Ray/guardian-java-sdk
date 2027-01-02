package io.github.prottayray.guardian.spring.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

class HeldResponseTest {

    private static final int LIMIT = 10;

    private final MockHttpServletResponse sent = new MockHttpServletResponse();
    private final HeldResponse response =
            new HeldResponse(sent, LIMIT, (held, isComplete) -> sent.addCookie(new Cookie("run", "next")), () -> {});

    // These methods came with Servlet 6.1, so only applications with Spring Boot 4 call them.
    @Test
    void whenApplicationRedirectsWithStatus_thenCookiesComeFirst() throws IOException {
        response.getWriter().write("old");

        response.sendRedirect("/next", 303);

        assertThat(response.isCommitted()).isTrue();
        assertThat(response.getStatus()).isEqualTo(303);
        assertThat(response.redirectLocation()).contains("/next");
        assertThat(sent.isCommitted()).isFalse();
        assertThatIllegalStateException().isThrownBy(() -> response.sendRedirect("/other", true));
        response.finish();
        assertThat(sent.getStatus()).isEqualTo(303);
        assertThat(sent.getHeader("Location")).isEqualTo("/next");
        assertThat(sent.getCookie("run")).isNotNull();
        assertThat(sent.getContentAsString()).isEmpty();
    }

    @Test
    void whenRedirectKeepsTheBody_thenItIsSent() throws IOException {
        response.getWriter().write("moved");

        response.sendRedirect("/next", false);
        response.finish();

        assertThat(sent.getStatus()).isEqualTo(302);
        assertThat(sent.getContentAsString()).isEqualTo("moved");
    }

    // Nothing is held any more, so waiting for the end would lose the error.
    @Test
    void whenErrorComesAfterTheBodyWasReleased_thenItIsSentAtOnce() throws IOException {
        response.now();

        response.sendError(418);

        assertThat(sent.getStatus()).isEqualTo(418);
        assertThat(sent.isCommitted()).isTrue();
        assertThat(sent.getCookie("run")).isNotNull();
    }

    // A wrapper, such as the one of Spring, asks for the writer only once.
    @Test
    void whenResponseIsReset_thenTheSameWriterGoesOnWithTheNewEncoding() throws IOException {
        response.setCharacterEncoding("ISO-8859-1");
        PrintWriter writer = response.getWriter();
        writer.write("ü");
        writer.close();

        response.reset();
        response.setCharacterEncoding("UTF-8");
        writer.write("ö");
        response.finish();

        assertThat(sent.getContentAsByteArray()).isEqualTo("ö".getBytes(StandardCharsets.UTF_8));
    }
}

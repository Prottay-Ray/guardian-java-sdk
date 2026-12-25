package io.github.prottayray.guardian.spring.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class GuardedServletRequestTest {

    @Test
    void whenMockMvcAsksForAsyncContextOfNormalRequest_thenThereIsNone() {
        GuardedServletRequest request = new GuardedServletRequest(new MockHttpServletRequest(), 1);
        request.hold(
                new HeldResponse(new MockHttpServletResponse(), 1, (response, isComplete) -> {}, () -> {}),
                RequestThread.of(request));

        assertThat(request.getAsyncContext()).isNull();
    }
}

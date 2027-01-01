package io.github.prottayray.guardian.spring.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.test.internal.GuardianCustomizerFactory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

// A test that knows nothing about Guardian, in an application that is set up for production.
@SpringBootTest(
        classes = Shop.class,
        properties = {
            "guardian.server-url=not a url",
            "guardian.keys.k1=not a key",
            "guardian.keys.old=${MISSING_VARIABLE}",
            "guardian.active-key-id=k1",
            "guardian.redis.url=${MISSING_VARIABLE}",
            "guardian.redis.sentinel.master=main"
        })
@UsesMockMvc
class WithoutFlowsTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    FlowContext flow;

    @Autowired
    GuardianTester guardian;

    @Test
    void whenTestHasNoFlows_thenEveryRequestPasses() throws Exception {
        mvc.perform(post("/bookings")).andExpect(status().isOk());

        assertThat(flow.runs()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "off"})
    void whenGuardianIsOff_thenFlowsCannotBeUsed(String value) {
        assertThatThrownBy(() -> new SpringApplicationBuilder(Shop.class)
                        .initializers(context -> new GuardianCustomizerFactory()
                                .createContextCustomizer(PaymentTest.class, List.of())
                                .customizeContext(context, null))
                        .run("--guardian.enabled=" + value, "--server.port=0"))
                .hasMessageContaining("@GuardianFlows has no effect")
                .hasMessageContaining("guardian.enabled must not be false");
    }

    @Test
    void whenUserNeedsFlow_thenMessageSaysHowToAddOne() {
        assertThatThrownBy(() -> guardian.newUser().after("Pay")).hasMessageContaining("Add @GuardianFlows");
    }
}

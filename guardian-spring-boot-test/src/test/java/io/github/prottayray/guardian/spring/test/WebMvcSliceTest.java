package io.github.prottayray.guardian.spring.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** A test with only the controllers, for the service at the end of the flow. */
@UsesWebMvcTest
@ContextConfiguration(classes = Shop.class)
@TestPropertySource(properties = "guardian.service-name=booking-service")
@GuardianFlows("flows/booking.json")
class WebMvcSliceTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    GuardianTester guardian;

    @Test
    void whenFlowEnds_thenUserHasNoRun() throws Exception {
        TestUser user = guardian.newUser().after("Payment received", Map.of("bookingId", 7));

        mvc.perform(post("/confirmations").cookie(user.cookie()))
                .andExpect(status().isOk())
                .andExpect(content().string("confirmed 7"));

        assertThat(user).hasNoRun();
    }

    @Test
    void whenFlowStarts_thenContextHasWhatTheStageKeeps() throws Exception {
        TestUser user = guardian.newUser();

        mvc.perform(post("/bookings").cookie(user.cookie())).andExpect(status().isOk());

        assertThat(user).isAt("Create booking").hasValue("price", 120).hasNoValue("note");
    }
}

package io.github.prottayray.guardian.spring.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Two flows with the same payment page, which both share their requests. */
@SpringBootTest(classes = Shop.class, properties = "spring.application.name=payment-service")
@UsesMockMvc
@GuardianFlows({"flows/hotel.json", "flows/tour.json"})
class SharedRequestTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    GuardianTester guardian;

    @Test
    void whenUserIsInOneOfTheFlows_thenTheOtherOneLetsThemPay() throws Exception {
        TestUser user = guardian.newUser();
        user.in("Tour").after("Book tour");

        pay(user).andExpect(status().isOk());

        assertThat(user.in("Tour")).hasNoRun();
    }

    @Test
    void whenUserIsInNoFlow_thenNobodyLetsThemPay() throws Exception {
        pay(guardian.newUser())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FLOW_RUN_NOT_FOUND"));
    }

    private ResultActions pay(TestUser user) throws Exception {
        return mvc.perform(post("/payments")
                .cookie(user.cookie())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentId\": \"p-1\"}"));
    }
}

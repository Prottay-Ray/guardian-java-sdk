/**
 * Tests an application that uses Guardian, without guardian-server, keys and Redis.
 *
 * <p>Begin with {@link io.github.prottayray.guardian.spring.test.GuardianFlows}, which gives a test of Spring Boot its
 * flows from a file. Then create a user with {@link io.github.prottayray.guardian.spring.test.GuardianTester}, and send
 * requests with the cookie of this user:
 *
 * <pre>{@code
 * @SpringBootTest
 * @AutoConfigureMockMvc
 * @GuardianFlows("flows/booking.json")
 * class PaymentTest {
 *
 *     @Autowired MockMvc mvc;
 *     @Autowired GuardianTester guardian;
 *
 *     @Test
 *     void paysForBooking() throws Exception {
 *         TestUser user = guardian.newUser().after("Create booking", Map.of("bookingId", 7, "price", 120));
 *
 *         mvc.perform(post("/payments").cookie(user.cookie())).andExpect(status().isOk());
 *
 *         assertThat(user).isAt("Pay").hasValue("paymentId", "p-1");
 *     }
 * }
 * }</pre>
 *
 * <p>A {@link io.github.prottayray.guardian.spring.test.TestUser} can begin in the middle of a flow, as here, and can let
 * time pass. {@code assertThat(user)} says where the run is.
 *
 * @see <a href="https://github.com/Prottay-Ray/guardian-java-sdk/blob/main/docs/testing.md">Test your application</a>
 */
@NullMarked
package io.github.prottayray.guardian.spring.test;

import org.jspecify.annotations.NullMarked;

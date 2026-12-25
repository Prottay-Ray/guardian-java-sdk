package io.github.prottayray.guardian.spring.test;

import io.github.prottayray.guardian.spring.FlowContext;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.Callable;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Both services of the example. A property says which one the application is. */
@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
@Import(Shop.Requests.class)
class Shop {

    /** The module for tests has one too, which must not get in the way. */
    @Bean
    InstantSource shopTime() {
        return InstantSource.system();
    }

    @RestController
    static class Requests {

        private final FlowContext flow;
        private final InstantSource time;

        Requests(FlowContext flow, InstantSource time) {
            this.flow = flow;
            this.time = time;
        }

        @PostMapping("/bookings")
        String book() {
            flow.put("bookingId", 7);
            flow.put("price", 120);
            flow.put("note", "not on the list of the stage");
            return "booked at " + time.instant();
        }

        @PostMapping("/payments")
        String pay(@RequestBody Map<String, Object> payment) {
            flow.put("paymentId", payment.get("paymentId"));
            return "paid";
        }

        @PostMapping("/payments/received")
        Callable<String> receive() {
            return () -> "received";
        }

        @PostMapping("/confirmations")
        String confirm() {
            return "confirmed " + flow.get("bookingId", Integer.class).orElseThrow();
        }

        @PostMapping({"/codes", "/codes/tries", "/opened"})
        ResponseEntity<String> code() {
            return ResponseEntity.ok("ok");
        }
    }
}

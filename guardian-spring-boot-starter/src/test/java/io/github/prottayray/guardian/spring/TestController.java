package io.github.prottayray.guardian.spring;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** Handlers that answer in every way that an application can. */
@RestController
class TestController {

    private static final String BOOKING_ID = "bookingId";
    private static final int EVENTS = 3;

    private final FlowContext flowContext;
    private volatile SseEmitter waiting;

    TestController(FlowContext flowContext) {
        this.flowContext = flowContext;
    }

    @PostMapping({"/bookings", "/monitored-bookings", "/context-only-bookings"})
    Map<String, Object> book() {
        flowContext.put(BOOKING_ID, 42);
        return Map.of("id", 42);
    }

    @PostMapping({"/payments", "/monitored-payments", "/context-only-payments"})
    Map<String, Object> pay(@RequestBody(required = false) Map<String, Object> payment) {
        return Map.of(
                "paid", flowContext.get(BOOKING_ID, Long.class).orElse(0L),
                "flows", flowContext.runs().stream().map(FlowRun::flowName).toList(),
                "received", payment == null ? Map.of() : payment);
    }

    @PostMapping({"/huge-context", "/monitored-huge-context"})
    String putHugeContext() {
        flowContext.put("text", "x".repeat(5_000));
        return "done";
    }

    @PostMapping("/large-context")
    String putLargeContext() {
        flowContext.put("text", "x".repeat(2_000));
        return "done";
    }

    @PostMapping("/echo")
    String echo(@RequestBody(required = false) String body) {
        return "Received " + body;
    }

    @PostMapping("/status")
    ResponseEntity<Map<String, Object>> answerWith(@RequestParam int status, @RequestParam String state) {
        return ResponseEntity.status(status).body(Map.of("state", state));
    }

    @PostMapping("/exception")
    String fail() {
        throw new IllegalStateException("This handler fails");
    }

    @PostMapping("/exception-after-output")
    void failLate(HttpServletResponse response) throws IOException {
        response.getWriter().write("half of it");
        throw new IllegalStateException("This handler fails");
    }

    @PostMapping("/not-found")
    String answerWithError() {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    @PostMapping("/redirect")
    void redirect(HttpServletResponse response) throws IOException {
        response.sendRedirect("/elsewhere?a=b");
    }

    @PostMapping("/writer")
    void write(HttpServletResponse response) throws IOException {
        response.setContentType("text/plain;charset=UTF-8");
        response.getWriter().write("dropped");
        response.resetBuffer();
        response.getWriter().write("grüße");
        response.flushBuffer();
        response.getWriter().write("!");
    }

    @PostMapping("/large")
    byte[] answerWithMuch(@RequestParam int size) {
        return new byte[size];
    }

    @PostMapping("/callable")
    Callable<Map<String, Object>> callable() {
        flowContext.put(BOOKING_ID, 43);
        return () -> Map.of("async", true);
    }

    @PostMapping("/callable-exception")
    Callable<String> failingCallable() {
        return () -> {
            throw new IllegalStateException("This handler fails");
        };
    }

    @PostMapping("/servlet-async")
    void answerFromAnotherThread(HttpServletRequest request, HttpServletResponse response) {
        AsyncContext context = request.startAsync(request, response);
        CompletableFuture.runAsync(() -> {
            try {
                context.getResponse().getWriter().write("from another thread");
            } catch (IOException exception) {
                throw new IllegalStateException(exception);
            } finally {
                context.complete();
            }
        });
    }

    @PostMapping("/stream")
    StreamingResponseBody stream() {
        return output -> {
            for (int i = 0; i < EVENTS; i++) {
                output.write('a');
                output.flush();
            }
        };
    }

    @PostMapping(path = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter sendEvents() throws IOException {
        SseEmitter emitter = new SseEmitter();
        for (String event : List.of("one", "two")) {
            emitter.send(event);
        }
        emitter.complete();
        return emitter;
    }

    @PostMapping(path = "/events-on-demand", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter waitForNextEvent() throws IOException {
        waiting = new SseEmitter();
        waiting.send("one");
        return waiting;
    }

    @PostMapping("/next-event")
    void sendNextEvent() throws IOException {
        waiting.send("two");
        waiting.complete();
    }
}

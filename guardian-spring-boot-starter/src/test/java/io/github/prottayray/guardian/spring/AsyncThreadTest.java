package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

/*
 * Filters before Guardian, such as those of Spring Security, still use the response after the handler returned. Only
 * one thread at a time can use the response of a server, so another one must not add cookies meanwhile.
 */
class AsyncThreadTest {

    private static final List<String> PATHS = List.of(
            "completes",
            "fails",
            "events",
            "much",
            "completes-itself",
            "dispatches",
            "times-out",
            "never-returns",
            "never-returns-much",
            "completes-and-fails",
            "completes-twice");
    private static final int MUCH = 300_000;

    private static TestApplication application;

    private final Browser browser = application.newBrowser();

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(
                PATHS.stream()
                        .map(path -> flow(PATHS.indexOf(path) + 1)
                                .stage(path)
                                .stage("payments")
                                .build())
                        .toList(),
                Handlers.class,
                "guardian.body.max-response-size=1KB");
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @BeforeEach
    void forgetLastTest() {
        OuterFilter.forget();
    }

    // The other thread always works at the moment in which the request thread is in the filter outside of Guardian.
    @ParameterizedTest
    @CsvSource({
        "/completes, 200, true, completed",
        "/fails, 418, false, ",
        "/events, 200, true, 'data:one\n\n'",
        "/completes-itself, 200, true, by itself",
        "/dispatches, 200, true, dispatched",
        "/times-out, 200, true, late",
        "/never-returns, 200, true, waited"
    })
    void whenOtherThreadEndsRequest_thenOnlyOneThreadUsesTheResponse(
            String path, int status, boolean isDone, String body) {
        HttpResponse<String> response = browser.post(path);

        assertThat(OuterFilter.PROBLEMS).isEmpty();
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(browser.cookies()).hasSize(isDone ? 1 : 0);
        if (body != null) {
            assertThat(response.body()).isEqualTo(body);
        }
    }

    @Test
    void whenOtherThreadWritesMoreThanIsHeld_thenItWaitsForTheRequestThread() {
        assertThat(browser.post("/much").body()).hasSize(MUCH);

        assertThat(OuterFilter.PROBLEMS).isEmpty();
        assertThat(browser.cookies()).hasSize(1);
    }

    // Nobody may wait for a request thread that waits itself.
    @Test
    void whenRequestThreadWaitsForTheOneThatWritesMuch_thenBothGoOn() {
        long begin = System.nanoTime();

        assertThat(browser.post("/never-returns-much").body()).hasSize(MUCH);

        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(4));
        assertThat(browser.cookies()).hasSize(1);
    }

    @Test
    void whenHandlerFailsAfterCompleting_thenStageIsNotDone() {
        assertThat(browser.post("/completes-and-fails").statusCode()).isEqualTo(500);

        assertThat(browser.cookies()).isEmpty();
    }

    // As without Guardian, where the server throws it.
    @Test
    void whenHandlerCompletesTwice_thenItLearnsItAndTheFirstTimeCounts() {
        assertThat(browser.post("/completes-twice").body()).isEqualTo("once");

        assertThat(browser.cookies()).hasSize(1);
    }

    // Another dispatch would go through Spring Security again, which may not know the user any more.
    @ParameterizedTest
    @ValueSource(strings = {"/completes", "/completes-itself", "/never-returns", "/much", "/times-out"})
    void whenOtherThreadCompletes_thenFiltersSeeNoOtherDispatch(String path) {
        browser.post(path);

        assertThat(OuterFilter.PASSES).containsExactly(DispatcherType.REQUEST);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(AsyncHandlers.class)
    static class Handlers {

        @Bean
        FilterRegistrationBean<OuterFilter> outerFilter() {
            FilterRegistrationBean<OuterFilter> registration = new FilterRegistrationBean<>(new OuterFilter());
            registration.setOrder(-200);
            registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC));
            return registration;
        }
    }

    // Like a filter that adds headers at the end, only slower.
    static class OuterFilter extends OncePerRequestFilter {

        static final Queue<String> PROBLEMS = new ConcurrentLinkedQueue<>();
        static final Queue<DispatcherType> PASSES = new ConcurrentLinkedQueue<>();
        private static volatile CountDownLatch handlerReturned = new CountDownLatch(1);
        private static volatile CountDownLatch otherThreadIsDone = new CountDownLatch(1);

        static void forget() {
            PROBLEMS.clear();
            PASSES.clear();
            handlerReturned = new CountDownLatch(1);
            otherThreadIsDone = new CountDownLatch(1);
        }

        static void runWhenHandlerReturned(Work work) {
            CompletableFuture.runAsync(() -> {
                await(handlerReturned, 5_000);
                try {
                    work.run();
                } catch (IOException exception) {
                    PROBLEMS.add(exception.toString());
                } finally {
                    otherThreadIsDone.countDown();
                }
            });
        }

        private static boolean await(CountDownLatch latch, long milliseconds) {
            try {
                return latch.await(milliseconds, TimeUnit.MILLISECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override
        protected boolean shouldNotFilterAsyncDispatch() {
            return false;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            PASSES.add(request.getDispatcherType());
            WatchedResponse watched = new WatchedResponse(response, Thread.currentThread());
            chain.doFilter(request, watched);
            handlerReturned.countDown();
            // The other thread has time to do something wrong, but can also wait for this one.
            await(otherThreadIsDone, 300);
            watched.owner = null;
        }
    }

    // Notices a thread that adds a header while another one is still in the filter.
    static final class WatchedResponse extends HttpServletResponseWrapper {

        private volatile Thread owner;

        WatchedResponse(HttpServletResponse response, Thread owner) {
            super(response);
            this.owner = owner;
        }

        @Override
        public void addHeader(String name, String value) {
            Thread current = owner;
            if (HttpHeaders.SET_COOKIE.equals(name) && current != null && current != Thread.currentThread()) {
                OuterFilter.PROBLEMS.add("Two threads use the response");
            }
            super.addHeader(name, value);
        }
    }

    @RestController
    static class AsyncHandlers {

        @PostMapping("/completes")
        void complete(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            OuterFilter.runWhenHandlerReturned(() -> {
                context.getResponse().getWriter().write("completed");
                context.complete();
            });
        }

        @PostMapping("/fails")
        void fail(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            OuterFilter.runWhenHandlerReturned(() -> {
                ((HttpServletResponse) context.getResponse()).sendError(418);
                context.complete();
            });
        }

        @PostMapping("/events")
        void sendEvent(HttpServletRequest request, HttpServletResponse response) {
            response.setContentType("text/event-stream");
            AsyncContext context = request.startAsync(request, response);
            OuterFilter.runWhenHandlerReturned(() -> {
                context.getResponse().getWriter().write("data:one\n\n");
                context.getResponse().flushBuffer();
                context.complete();
            });
        }

        @PostMapping("/much")
        void writeMuch(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            OuterFilter.runWhenHandlerReturned(() -> {
                context.getResponse().getOutputStream().write(new byte[MUCH]);
                context.complete();
            });
        }

        @PostMapping("/completes-itself")
        void completeAtOnce(HttpServletRequest request, HttpServletResponse response) throws IOException {
            AsyncContext context = request.startAsync(request, response);
            context.getResponse().getWriter().write("by itself");
            context.complete();
        }

        @PostMapping("/dispatches")
        void dispatch(HttpServletRequest request, HttpServletResponse response) throws IOException {
            if (request.getDispatcherType() == DispatcherType.ASYNC) {
                response.getWriter().write("dispatched");
                return;
            }
            AsyncContext context = request.startAsync(request, response);
            OuterFilter.runWhenHandlerReturned(context::dispatch);
        }

        @PostMapping("/times-out")
        void timeOut(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            context.setTimeout(100);
            context.addListener(new CompletingListener());
        }

        // The request thread waits for the other one, although it should not.
        @PostMapping("/never-returns")
        void waitForOtherThread(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            CompletableFuture.runAsync(() -> {
                        try {
                            context.getResponse().getWriter().write("waited");
                            context.complete();
                        } catch (IOException exception) {
                            OuterFilter.PROBLEMS.add(exception.toString());
                        }
                    })
                    .join();
        }

        @PostMapping("/never-returns-much")
        void waitForMuch(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            CompletableFuture.runAsync(() -> {
                        try {
                            context.getResponse().getOutputStream().write(new byte[MUCH]);
                            context.complete();
                        } catch (IOException exception) {
                            OuterFilter.PROBLEMS.add(exception.toString());
                        }
                    })
                    .join();
        }

        @PostMapping("/completes-twice")
        void completeTwice(HttpServletRequest request, HttpServletResponse response) throws IOException {
            AsyncContext context = request.startAsync(request, response);
            context.complete();
            try {
                context.complete();
                context.getResponse().getWriter().write("twice");
            } catch (IllegalStateException exception) {
                context.getResponse().getWriter().write("once");
            }
        }

        @PostMapping("/completes-and-fails")
        void failAfterwards(HttpServletRequest request, HttpServletResponse response) {
            request.startAsync(request, response).complete();
            throw new IllegalStateException("This handler fails");
        }
    }

    static final class CompletingListener implements AsyncListener {

        @Override
        public void onTimeout(AsyncEvent event) throws IOException {
            event.getAsyncContext().getResponse().getWriter().write("late");
            event.getAsyncContext().complete();
        }

        @Override
        public void onComplete(AsyncEvent event) {}

        @Override
        public void onError(AsyncEvent event) {}

        @Override
        public void onStartAsync(AsyncEvent event) {}
    }

    @FunctionalInterface
    interface Work {

        void run() throws IOException;
    }
}

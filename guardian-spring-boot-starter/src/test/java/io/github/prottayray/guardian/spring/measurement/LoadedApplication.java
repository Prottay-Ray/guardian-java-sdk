package io.github.prottayray.guardian.spring.measurement;

import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import com.sun.management.UnixOperatingSystemMXBean;
import io.github.prottayray.guardian.spring.FlowContext;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** An application that runs in a process of its own, so that only its own work and memory are measured. */
@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@Import(LoadedApplication.Handlers.class)
@SuppressWarnings("HideUtilityClassConstructor") // Spring creates it.
public class LoadedApplication {

    /** Starts the application. The arguments are its properties. */
    public static void main(String... arguments) {
        SpringApplication.run(LoadedApplication.class, arguments);
    }

    /** One handler for all stages, and one that says what the process uses. */
    @RestController
    static class Handlers {

        private final FlowContext flowContext;

        Handlers(FlowContext flowContext) {
            this.flowContext = flowContext;
        }

        @PostMapping("/**")
        Map<String, Object> answer(@RequestBody Map<String, Object> body) {
            flowContext.put("id", body.get("id"));
            return Map.of("id", body.get("id"), "state", "done");
        }

        /** A handler that answers later, in every way that there is. Some of them never answer. */
        @PostMapping(path = "/**", params = "as")
        @Nullable Object answerLater(@RequestParam String as, HttpServletRequest request) throws IOException {
            flowContext.put("id", 1);
            switch (as) {
                case "callable" -> {
                    return (Callable<String>) () -> "done";
                }
                case "timeout" -> {
                    return new DeferredResult<String>(100L, "too late");
                }
                case "events", "endless" -> {
                    return sendEvents("events".equals(as));
                }
                case "thread", "forgotten" -> {
                    startThread(request, "thread".equals(as));
                    return null;
                }
                case "large" -> {
                    return new byte[400_000];
                }
                default -> throw new IllegalStateException("This handler fails");
            }
        }

        private static SseEmitter sendEvents(boolean ends) throws IOException {
            SseEmitter emitter = new SseEmitter(300L);
            emitter.send("one");
            if (ends) {
                CompletableFuture.runAsync(emitter::complete);
            }
            return emitter;
        }

        private static void startThread(HttpServletRequest request, boolean ends) {
            AsyncContext context = request.startAsync();
            context.setTimeout(300);
            if (ends) {
                CompletableFuture.runAsync(context::complete);
            }
        }

        /** What the process has used since it started, and what it holds now. */
        @GetMapping("/usage")
        Map<String, Long> usage(@RequestParam boolean collectGarbage) {
            if (collectGarbage) {
                System.gc();
            }
            Map<String, Long> usage = new TreeMap<>();
            ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
            usage.put("threads", (long) threads.getThreadCount());
            usage.put(
                    "allocated",
                    Arrays.stream(threads.getThreadAllocatedBytes(threads.getAllThreadIds()))
                            .filter(bytes -> bytes > 0)
                            .sum());
            usage.put(
                    "heap",
                    ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
            usage.put(
                    "nonHeap",
                    ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getUsed());
            usage.put(
                    "garbageMs",
                    ManagementFactory.getGarbageCollectorMXBeans().stream()
                            .mapToLong(GarbageCollectorMXBean::getCollectionTime)
                            .sum());
            OperatingSystemMXBean system = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
            usage.put("cpuNs", system.getProcessCpuTime());
            if (system instanceof UnixOperatingSystemMXBean unix) {
                usage.put("files", unix.getOpenFileDescriptorCount());
            }
            return usage;
        }
    }
}

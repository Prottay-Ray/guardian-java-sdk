package io.github.prottayray.guardian.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Reads what the actuator of an application shows, as the monitoring of an operator does. */
record Monitoring(TestApplication application) {

    static final String[] PROPERTIES = {
        "management.endpoints.web.exposure.include=health,prometheus",
        "management.endpoint.health.show-details=always",
        "management.endpoint.health.probes.enabled=true"
    };

    /** Adds properties to those that every test with monitoring needs. */
    static String[] with(String... more) {
        String[] all = Arrays.copyOf(PROPERTIES, PROPERTIES.length + more.length);
        System.arraycopy(more, 0, all, PROPERTIES.length, more.length);
        return all;
    }

    /** The lines of the metrics of Guardian. */
    List<String> metrics() {
        return get("prometheus")
                .body()
                .lines()
                .filter(line -> line.startsWith("guardian_"))
                .toList();
    }

    /** The value of the only metric with this name and all of these labels, or null. */
    Double metric(String name, String... labels) {
        List<Double> values = metrics().stream()
                .filter(line -> line.startsWith(name + "{") || line.startsWith(name + " "))
                .filter(line -> Arrays.stream(labels).allMatch(line::contains))
                .map(line -> line.substring(line.lastIndexOf(' ') + 1))
                .map(value -> "+Inf".equals(value) ? Double.POSITIVE_INFINITY : Double.parseDouble(value))
                .toList();
        assertThat(values).as(name + Arrays.toString(labels)).hasSizeLessThan(2);
        return values.isEmpty() ? null : values.get(0);
    }

    HttpResponse<String> get(String endpoint) {
        return application.newBrowser().send("GET", "/actuator/" + endpoint, "", new byte[0]);
    }

    static void waitUntil(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("time").isLessThan(end);
            try {
                Thread.sleep(50);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }
    }
}

package io.github.prottayray.guardian.spring.test.internal;

import java.net.HttpCookie;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BinaryOperator;

/** The cookies of Guardian that the browser of a user would have. Several requests can use it at the same time. */
final class CookieJar {

    private final Map<String, StoredCookie> cookies = new LinkedHashMap<>();
    private final Lock lock = new ReentrantLock();
    private final InstantSource time;

    CookieJar(InstantSource time) {
        this.time = time;
    }

    /** Does what a browser does with a header {@code Set-Cookie}. */
    void receive(String header) {
        for (HttpCookie cookie : HttpCookie.parse("Set-Cookie: " + header)) {
            put(cookie.getName(), cookie.getValue(), Duration.ofSeconds(cookie.getMaxAge()));
        }
    }

    void put(String name, String value, Duration maxAge) {
        lock.lock();
        try {
            if (maxAge.isZero()) {
                cookies.remove(name);
            } else {
                cookies.put(name, new StoredCookie(value, time.instant().plus(maxAge)));
            }
        } finally {
            lock.unlock();
        }
    }

    /** Names and values of the cookies that have not expired. */
    Map<String, String> current() {
        lock.lock();
        try {
            Instant now = time.instant();
            cookies.values().removeIf(cookie -> cookie.endsAt().isBefore(now));
            Map<String, String> values = new LinkedHashMap<>();
            cookies.forEach((name, cookie) -> values.put(name, cookie.value()));
            return values;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Lets time pass.
     *
     * @param change gets the name and the value of a cookie, and returns the value after this time
     */
    void letTimePass(Duration duration, BinaryOperator<String> change) {
        lock.lock();
        try {
            cookies.replaceAll((name, cookie) -> new StoredCookie(
                    change.apply(name, cookie.value()), cookie.endsAt().minus(duration)));
        } finally {
            lock.unlock();
        }
    }

    private record StoredCookie(String value, Instant endsAt) {}
}

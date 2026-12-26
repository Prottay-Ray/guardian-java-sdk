package io.github.prottayray.guardian.spring.measurement;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

/** Many users with a connection each, who send requests at a fixed rate. */
final class Clients {

    private static final AtomicInteger IDS = new AtomicInteger();

    private final int connections;
    private final long nanosecondsBetweenRequests;
    private final Map<String, Integer> answers = new ConcurrentHashMap<>();

    /**
     * Prepares the users.
     *
     * @param rate requests in a second, of all connections together
     */
    Clients(int connections, int rate) {
        this.connections = connections;
        this.nanosecondsBetweenRequests = TimeUnit.SECONDS.toNanos(1) * connections / rate;
    }

    /**
     * Sends requests for a while. Can only be called once.
     *
     * @param paths what one user does, before the next one uses the connection
     */
    Result run(int port, List<String> paths, long seconds) throws InterruptedException {
        Map<Integer, LongStream.Builder> times = new ConcurrentHashMap<>();
        // All connections exist before the first request counts.
        long begin = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(connections);
        long end = begin + TimeUnit.SECONDS.toNanos(seconds);
        Thread[] threads = new Thread[connections];
        for (int number = 0; number < connections; number++) {
            int id = number;
            LongStream.Builder own = LongStream.builder();
            times.put(id, own);
            long first = begin + nanosecondsBetweenRequests * id / connections;
            threads[id] = new Thread(() -> sendAll(port, paths, first, end, own));
            threads[id].start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        return new Result(
                times.values().stream()
                        .flatMapToLong(LongStream.Builder::build)
                        .sorted()
                        .toArray(),
                answers);
    }

    private void sendAll(int port, List<String> paths, long first, long end, LongStream.Builder times) {
        long next = first;
        while (next < end) {
            try (Connection connection = new Connection(port)) {
                while (next < end) {
                    String cookie = "";
                    int id = IDS.incrementAndGet();
                    for (String path : paths) {
                        TimeUnit.NANOSECONDS.sleep(next - System.nanoTime());
                        // Not from when it should be sent, because a computer wakes sleeping threads some ms too late.
                        long begin = System.nanoTime();
                        Connection.Answer answer = connection.send("POST", path, cookie, "{\"id\": " + id + "}");
                        times.add(System.nanoTime() - begin);
                        answers.merge(String.valueOf(answer.status()), 1, Integer::sum);
                        next += nanosecondsBetweenRequests;
                        cookie = answer.cookies().isEmpty() ? cookie : answer.cookieHeader();
                    }
                }
            } catch (IOException exception) {
                // Another connection takes over, as with a real client.
                answers.merge(exception.getClass().getSimpleName(), 1, Integer::sum);
                next += nanosecondsBetweenRequests;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * What happened.
     *
     * @param times in nanoseconds, the shortest first
     * @param answers how often each status or error came
     */
    record Result(long[] times, Map<String, Integer> answers) {}
}

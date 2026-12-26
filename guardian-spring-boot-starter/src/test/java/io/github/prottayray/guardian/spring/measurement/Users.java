package io.github.prottayray.guardian.spring.measurement;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Users of an application. Half of them do what they should, and the others ask for strange answers and hang up. */
final class Users {

    private static final int USERS_OF_A_KIND = 20;
    // Tomcat closes a connection after 100.
    private static final int REQUESTS_OF_A_CONNECTION = 99;
    private static final List<String> PATHS = List.of(
            "/products",
            "/flow-1/stage-1",
            "/flow-1/stage-2",
            "/flow-2/stage-1",
            "/flow-2/stage-2",
            "/flow-3/stage-1",
            "/flow-3/stage-2");
    private static final List<String> WAYS_TO_ANSWER =
            List.of("callable", "timeout", "events", "endless", "thread", "forgotten", "large", "exception");

    private final Map<String, Integer> answers = new ConcurrentHashMap<>();
    private final List<Thread> threads = new ArrayList<>();
    // A lookup refuses values that two runs have.
    private final AtomicLong lastId = new AtomicLong();
    private volatile boolean isOver;

    void start(int port) {
        isOver = false;
        for (int number = 0; number < USERS_OF_A_KIND; number++) {
            String way = WAYS_TO_ANSWER.get(number % WAYS_TO_ANSWER.size());
            startUser(() -> behave(port));
            startUser(() -> misbehave(port, way));
        }
    }

    void stop() throws InterruptedException {
        isOver = true;
        for (Thread thread : threads) {
            thread.join();
        }
        threads.clear();
    }

    /** How often the users got each status or exception. */
    Map<String, Integer> answers() {
        return new TreeMap<>(answers);
    }

    private void startUser(Runnable behaviour) {
        Thread thread = new Thread(behaviour);
        threads.add(thread);
        thread.start();
    }

    private void behave(int port) {
        while (!isOver) {
            try (Connection connection = new Connection(port)) {
                sendRequests(connection);
            } catch (IOException exception) {
                count(exception.getClass().getSimpleName());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void sendRequests(Connection connection) throws IOException, InterruptedException {
        String cookie = "";
        String body = "";
        for (int number = 0; number < REQUESTS_OF_A_CONNECTION && !isOver; number++) {
            String path = PATHS.get(number % PATHS.size());
            if (number % PATHS.size() == 0) {
                body = "{\"id\": " + lastId.incrementAndGet() + "}";
            }
            Connection.Answer answer = connection.send("POST", path, cookie, body);
            cookie = answer.cookies().isEmpty() ? cookie : answer.cookieHeader();
            count(String.valueOf(answer.status()));
            Thread.sleep(10);
        }
    }

    /** Hangs up in the middle of every second request. */
    private void misbehave(int port, String way) {
        for (int number = 0; !isOver; number++) {
            String path = "/flow-" + (number % 2 + 1) + "/stage-1?as=" + way;
            try (Connection connection = new Connection(port)) {
                if (number % 4 < 2) {
                    connection.send("POST", path, "", "{}");
                } else {
                    connection.sendAndHangUp(path);
                }
                Thread.sleep(20);
            } catch (IOException exception) {
                count("strange " + exception.getClass().getSimpleName());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void count(String answer) {
        answers.merge(answer, 1, Integer::sum);
    }
}

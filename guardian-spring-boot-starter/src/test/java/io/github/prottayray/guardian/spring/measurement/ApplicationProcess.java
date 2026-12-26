package io.github.prottayray.guardian.spring.measurement;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.spring.TestApplication;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs {@link LoadedApplication} in a process of its own. */
final class ApplicationProcess implements AutoCloseable {

    private static final Duration LONGEST_START = Duration.ofMinutes(1);
    private static final Pattern NUMBER = Pattern.compile("\"(\\w+)\":(\\d+)");

    private final Process process;
    private final int port;

    private ApplicationProcess(Process process, int port) {
        this.process = process;
        this.port = port;
    }

    /**
     * Starts the application and waits until it answers.
     *
     * @param log where its output goes
     */
    static ApplicationProcess start(String serverUrl, File log, List<String> properties)
            throws IOException, InterruptedException {
        int port = freePort();
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx512m",
                "-Xms512m",
                "-cp",
                System.getProperty("java.class.path"),
                LoadedApplication.class.getName(),
                "--server.address=127.0.0.1",
                "--server.port=" + port,
                "--" + TestApplication.WITH_SPRING_SECURITY + TestApplication.SECURITY,
                "--spring.application.name=" + FakeGuardianServer.SERVICE_NAME,
                "--guardian.server-url=" + serverUrl,
                "--guardian.credential-id=" + FakeGuardianServer.CREDENTIAL_ID,
                "--guardian.credential-secret=" + FakeGuardianServer.SECRET,
                "--guardian.keys.k1=" + TestApplication.randomKey()));
        properties.forEach(property -> command.add("--" + property));
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(log)
                .start();
        ApplicationProcess application = new ApplicationProcess(process, port);
        application.waitUntilItAnswers(log);
        return application;
    }

    private void waitUntilItAnswers(File log) throws InterruptedException {
        long end = System.nanoTime() + LONGEST_START.toNanos();
        while (!answers()) {
            if (!process.isAlive() || System.nanoTime() > end) {
                close();
                throw new IllegalStateException("The application did not start. Its log is " + log);
            }
            Thread.sleep(100);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private boolean answers() {
        try {
            usage(false);
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    int port() {
        return port;
    }

    /** What the process uses. The numbers are those of {@link LoadedApplication}. */
    Map<String, Long> usage(boolean collectGarbage) throws IOException {
        try (Connection connection = new Connection(port)) {
            Matcher matcher = NUMBER.matcher(connection
                    .send("GET", "/usage?collectGarbage=" + collectGarbage, "", "")
                    .body());
            Map<String, Long> usage = new HashMap<>();
            while (matcher.find()) {
                usage.put(matcher.group(1), Long.valueOf(matcher.group(2)));
            }
            return usage;
        }
    }

    @Override
    public void close() {
        process.destroy();
        try {
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}

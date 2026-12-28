package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.BrokenNetwork;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The ways to reach Redis. */
@ExtendWith(OutputCaptureExtension.class)
class RedisConnectionTest {

    private static final List<SampleFlow> FLOWS = List.of(flow(1).stage("bookings")
            .stage("payments", "storagePolicy", "SERVER", "indexParams", "{'booking': [context.bookingId]}")
            .stage(
                    "echo",
                    "resolutionPolicy",
                    "IDENTIFIER_ONLY",
                    "lookupParams",
                    "{'booking': [int(request.query.id)]}")
            .build());
    private static final String WRONG_PASSWORD = "answered with the error WRONGPASS";
    /** {@code docs/redis.md} has the same list. */
    private static final String[] RIGHTS = {
        "resetkeys",
        "~guardian:*",
        "-@all",
        "+evalsha",
        "+eval",
        "+get",
        "+set",
        "+del",
        "+hset",
        "+hget",
        "+hmget",
        "+hgetall",
        "+pttl",
        "+pexpire",
        "+pexpireat",
        "+zadd",
        "+zrem",
        "+zremrangebyscore",
        "+zrangebyscore",
        "+time",
        "+ping",
        "+client|setinfo"
    };

    @Test
    void whenUserMayOnlyDoWhatGuardianNeeds_thenRunsWork(CapturedOutput output) {
        try (RedisServer redis = RedisServer.start()) {
            String[] user = {"ACL", "SETUSER", "shop", "on", ">a-password"};
            String[] command = new String[user.length + RIGHTS.length];
            System.arraycopy(user, 0, command, 0, user.length);
            System.arraycopy(RIGHTS, 0, command, user.length, RIGHTS.length);
            assertThat(redis.cli(command)).containsExactly("OK");

            assertRunsWork(
                    "guardian.redis.host=" + redis.host(),
                    "guardian.redis.port=" + redis.port(),
                    "guardian.redis.username=shop",
                    "guardian.redis.password=a-password",
                    "guardian.redis.database=0");

            assertThat(redis.cli("ACL", "LOG")).as("refused commands").allMatch(String::isEmpty);
            assertThat(output).doesNotContain("a-password");
        }
    }

    @Test
    void whenServerIsDownAtStartup_thenConfigurationComesFromRedis(CapturedOutput output) {
        try (RedisServer redis = RedisServer.start()) {
            String[] properties = {
                "guardian.redis.host=" + redis.host(),
                "guardian.redis.port=" + redis.port(),
                "guardian.keys.k1=" + TestApplication.randomKey()
            };
            assertRunsWork(properties);

            String[] withoutServer = Arrays.copyOf(properties, properties.length + 2);
            withoutServer[properties.length] = "guardian.server-url=http://127.0.0.1:1";
            withoutServer[properties.length + 1] = "guardian.configuration.startup-timeout=0s";
            assertRunsWork(withoutServer);

            assertThat(output).contains("uses those that were saved in the Redis of Guardian");
        }
    }

    /** A new container has no file yet, and somebody has just replaced the credential. */
    @Test
    void whenDiskIsEmptyAndCredentialIsNew_thenConfigurationComesFromRedis(
            CapturedOutput output, @TempDir Path directory) {
        try (RedisServer redis = RedisServer.start()) {
            String[] properties = {
                "guardian.redis.host=" + redis.host(),
                "guardian.redis.port=" + redis.port(),
                "guardian.keys.k1=" + TestApplication.randomKey(),
                "guardian.configuration.file=" + directory.resolve("first.json")
            };
            assertRunsWork(properties);
            assertThat(directory.resolve("first.json")).exists();

            String[] withoutServer = Arrays.copyOf(properties, properties.length + 3);
            withoutServer[properties.length - 1] = "guardian.configuration.file=" + directory.resolve("second.json");
            withoutServer[properties.length] = "guardian.server-url=http://127.0.0.1:1";
            withoutServer[properties.length + 1] = "guardian.configuration.startup-timeout=0s";
            withoutServer[properties.length + 2] = "guardian.credential-id=4711";
            assertRunsWork(withoutServer);

            assertThat(output)
                    .contains("saved in the Redis of Guardian", "the environment \"Development\" (ID 1)", "CHECK THAT");
        }
    }

    @Test
    void whenPasswordIsWrong_thenLogSaysSoWithoutIt(CapturedOutput output) {
        try (RedisServer redis = RedisServer.start("--requirepass", "right-password");
                TestApplication application = TestApplication.start(
                        FLOWS, "guardian.redis.url=redis://:wrong-password@" + redis.host() + ":" + redis.port())) {
            // Not at once, because the first attempt can fail for another reason.
            Monitoring.waitUntil(() -> output.getAll().contains(WRONG_PASSWORD));
            assertThat(output).doesNotContain("wrong-password");
            Browser user = application.newBrowser();
            user.post("/bookings");
            assertThat(user.post("/payments").statusCode()).isEqualTo(503);
        }
    }

    /** For example, a proxy is ready before Redis is. Without this, nobody would learn why it still does not work. */
    @Test
    void whenAnotherProblemHidesTheWrongPassword_thenLogSaysItOnceAsSoonAsGuardianLearnsIt(CapturedOutput output)
            throws IOException {
        try (RedisServer redis = RedisServer.start("--requirepass", "right-password");
                BrokenNetwork network = new BrokenNetwork(redis.host(), redis.port())) {
            network.cut();
            try (TestApplication application = TestApplication.start(
                    FLOWS, "guardian.redis.url=redis://:wrong-password@127.0.0.1:" + network.port())) {
                assertThat(output)
                        // In brackets is how the connection ended. That is not always the same.
                        .containsPattern("cannot be reached \\(\\w+\\)\\. The application starts without it")
                        .doesNotContain(WRONG_PASSWORD);
                int before = network.connections();

                network.repair();

                Monitoring.waitUntil(() -> output.getAll().contains(WRONG_PASSWORD + ". Guardian tries again"));
                Monitoring.waitUntil(() -> network.connections() >= before + 3);
                assertThat(output.getAll().split(WRONG_PASSWORD, -1)).hasSize(2);
                assertThat(output).doesNotContain("wrong-password");
                Browser user = application.newBrowser();
                user.post("/bookings");
                assertThat(user.post("/payments").body()).contains("FLOW_UNAVAILABLE");
            }
        }
    }

    @Test
    void whenRedisUsesItsOwnCertificate_thenSslBundleMakesItTrusted(@TempDir Path directory)
            throws IOException, GeneralSecurityException, InterruptedException {
        Path store = directory.resolve("redis.p12");
        createCertificate(store);
        KeyStore keys = KeyStore.getInstance(store.toFile(), "store-password".toCharArray());
        try (RedisServer redis = RedisServer.startWithTls(
                pem("CERTIFICATE", keys.getCertificate("redis").getEncoded()),
                pem(
                        "PRIVATE KEY",
                        keys.getKey("redis", "store-password".toCharArray()).getEncoded()))) {
            Path certificate = Files.writeString(
                    directory.resolve("redis.crt"),
                    pem("CERTIFICATE", keys.getCertificate("redis").getEncoded()));

            assertRunsWork(
                    "guardian.redis.url=rediss://localhost:" + redis.port(),
                    "guardian.redis.ssl.bundle=redis",
                    "spring.ssl.bundle.pem.redis.truststore.certificate=file:" + certificate);
        }
    }

    @Test
    void whenSentinelKnowsTheAddress_thenGuardianFindsRedis() throws IOException {
        try (RedisServer redis = RedisServer.startWithSentinel()) {
            assertRunsWork(
                    "guardian.redis.sentinel.master=main",
                    "guardian.redis.sentinel.nodes=" + redis.host() + ":" + redis.sentinelPort());
        }
    }

    private static void assertRunsWork(String... properties) {
        // More than the default, because the computer of a build can be busy.
        String[] all = Arrays.copyOf(properties, properties.length + 1);
        all[properties.length] = "guardian.redis.timeout=2s";
        try (TestApplication application = TestApplication.startWithRedis(FLOWS, all)) {
            Browser user = application.newBrowser();
            for (String path : List.of("/bookings", "/payments", "/echo?id=42")) {
                assertThat(user.post(path).statusCode()).as(path).isEqualTo(200);
            }
        }
    }

    private static void createCertificate(Path store) throws IOException, InterruptedException {
        Process keytool = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "keytool")
                                .toString(),
                        "-genkeypair",
                        "-alias",
                        "redis",
                        "-keyalg",
                        "EC",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "SAN=dns:localhost",
                        "-storetype",
                        "PKCS12",
                        "-storepass",
                        "store-password",
                        "-keystore",
                        store.toString())
                .inheritIO()
                .start();
        assertThat(keytool.waitFor()).isZero();
    }

    private static String pem(String type, byte[] content) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(content) + "\n-----END " + type
                + "-----\n";
    }
}

package io.github.prottayray.guardian.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.spring.TestApplication;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

@ExtendWith(OutputCaptureExtension.class)
class StartupFailureTest {

    private static final String WRONG_SECRET = "BBECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

    private static final String OTHER_KEY = TestApplication.randomKey();

    @Test
    void whenNothingIsConfigured_thenEveryMissingPropertyIsNamed(CapturedOutput output) {
        startApplication();

        assertThat(output)
                .contains("- guardian.server-url is missing. Set it to the address of guardian-server")
                .contains("- guardian.service-name is missing. Set it, or spring.application.name,")
                .contains("- guardian.credential-id is missing.")
                .contains(
                        "- guardian.credential-secret is missing. Set the environment variable GUARDIAN_CREDENTIAL_SECRET")
                .contains("- guardian.keys is missing. Set the environment variable GUARDIAN_KEYS_K1")
                .contains("set guardian.enabled=false");
    }

    @Test
    void whenApplicationIsReactive_thenMessageSaysThatGuardianCannotProtectIt(CapturedOutput output) {
        startApplication("spring.main.web-application-type=reactive");

        assertThat(output)
                .contains("Guardian works only in Servlet applications (Spring MVC)")
                .contains("remove its starter or set guardian.enabled=false")
                .doesNotContain("guardian.server-url is missing");
    }

    @ParameterizedTest
    @CsvSource({"servlet, flase", "servlet, ''", "reactive, flase", "reactive, ''"})
    void whenSwitchIsNeitherTrueNorFalse_thenMessageSaysWhatIsAllowed(
            String type, String value, CapturedOutput output) {
        startApplication("spring.main.web-application-type=" + type, "guardian.enabled=" + value);

        assertThat(output)
                .contains("- guardian.enabled has the value \"" + value + "\". Set it to true or false")
                .contains("To run without Guardian, set guardian.enabled=false");
    }

    @Test
    void whenValuesAreWrong_thenMessageSaysWhatIsAllowed(CapturedOutput output) {
        startApplication(
                "guardian.server-url=https://admin:my-password@guardian.example.com",
                "spring.application.name=Booking Service",
                "guardian.credential-id=42",
                "guardian.credential-secret=my-wrong-secret",
                "guardian.configuration.refresh-interval=5m",
                "guardian.configuration.request-timeout=0s",
                "guardian.configuration.startup-timeout=-1s");

        assertThat(output)
                .contains("- guardian.server-url is not valid.")
                .contains("- spring.application.name, the default of guardian.service-name, has the value \"Booking")
                .contains("- guardian.credential-secret is not a secret of Guardian.")
                .contains("- guardian.configuration.refresh-interval must be between 1s and 30s")
                .contains("- guardian.configuration.request-timeout must be longer than 0s")
                .contains("- guardian.configuration.startup-timeout must not be negative")
                .doesNotContain("my-password")
                .doesNotContain("my-wrong-secret");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://guardian.example.com?token=my-password",
                "https://guardian.example.com#my-password",
                "https://admin:my-password@guardian example.com",
                "ftp://my-password.example.com",
                "https:///my-password"
            })
    void whenServerUrlIsNotOnlyAnAddress_thenMessageDoesNotRepeatIt(String url, CapturedOutput output) {
        startApplication("guardian.server-url=" + url);

        assertThat(output).contains("- guardian.server-url is not valid.").doesNotContain("my-password");
    }

    @Test
    void whenKeysAreWrong_thenMessageSaysWhyAndHidesThem(CapturedOutput output) {
        String key = TestApplication.randomKey();
        startApplication(
                "guardian.credential-secret=" + WRONG_SECRET,
                "guardian.keys.first=" + key,
                "guardian.keys.second=" + key,
                "guardian.keys.third=" + WRONG_SECRET,
                "guardian.keys.fourth=my-short-key",
                "guardian.keys.[k 5]=" + OTHER_KEY,
                "guardian.active-key-id=fifth",
                "guardian.cookie.max-total-size=1MB",
                "guardian.cookie.domain=https://example.com",
                "guardian.body.max-request-size=0");

        assertThat(output)
                .contains("- guardian.keys.second is the same as another key.")
                .contains("- guardian.keys.third is the same as guardian.credential-secret.")
                .contains("- guardian.keys.fourth ")
                .contains("- guardian.keys.k 5 has an ID that is not allowed.")
                .contains("- guardian.active-key-id is \"fifth\", but there is no guardian.keys.fifth")
                .contains("- guardian.cookie.max-total-size must be between 1KB and 64KB")
                .contains("- guardian.cookie.domain is not a domain.")
                .contains("- guardian.body.max-request-size must be between 1KB and 16384KB")
                .doesNotContain(key)
                .doesNotContain(WRONG_SECRET)
                .doesNotContain(OTHER_KEY)
                .doesNotContain("my-short-key");
    }

    @Test
    void whenRedisPropertiesAreWrong_thenMessageSaysWhatIsAllowed(CapturedOutput output) {
        startApplication(
                "guardian.redis.url=http://user:my-password@redis",
                "guardian.redis.host=redis",
                "guardian.redis.timeout=1m",
                "guardian.redis.max-context-size=2MB",
                "guardian.redis.ssl.bundle=missing");

        assertThat(output)
                .contains("- guardian.redis.url is not valid. Write it like rediss://user:password@redis.example.com")
                .contains("- guardian.redis.url is set together with guardian.redis.host")
                .contains("- guardian.redis.timeout must be between 1ms and 10s")
                .contains("- guardian.redis.max-context-size must be between 1B and 1024KB")
                .contains("- guardian.redis.ssl.bundle is \"missing\", but there is no such bundle")
                .doesNotContain("my-password");
    }

    @Test
    void whenSentinelPropertiesAreWrong_thenMessageSaysWhatIsMissing(CapturedOutput output) {
        startApplication(
                "guardian.redis.sentinel.master=main", "guardian.redis.database=-1", "guardian.redis.port=65536");

        assertThat(output)
                .contains("- guardian.redis.sentinel.nodes is missing. List the Sentinels")
                .contains("- guardian.redis.port must be between 1 and 65535")
                .contains("- guardian.redis.database must not be negative");
    }

    @Test
    void whenTwoKeysHaveNoActiveOne_thenMessageAsksForIt(CapturedOutput output) {
        startApplication(
                "guardian.keys.k1=" + TestApplication.randomKey(), "guardian.keys.k2=" + TestApplication.randomKey());

        assertThat(output).contains("- guardian.active-key-id is missing. With more than one key");
    }

    @Test
    void whenSecretIsRejected_thenMessageNamesThePropertiesToCheck(CapturedOutput output) throws IOException {
        try (FakeGuardianServer server = FakeGuardianServer.start()) {
            startApplication(
                    "guardian.server-url=" + server.url(),
                    "guardian.service-name=" + FakeGuardianServer.SERVICE_NAME,
                    "guardian.credential-id=" + FakeGuardianServer.CREDENTIAL_ID,
                    "guardian.credential-secret=" + WRONG_SECRET,
                    "guardian.keys.k1=" + TestApplication.randomKey());
        }

        assertThat(output)
                .contains("APPLICATION FAILED TO START")
                .contains("answered with status 401 SDK_AUTHENTICATION_FAILED")
                .contains("Check guardian.service-name, guardian.credential-id and guardian.credential-secret")
                .doesNotContain(WRONG_SECRET);
    }

    @Test
    void whenServerIsDownAndNothingIsSaved_thenMessageNamesTheRemediesAndUncheckedRequestsLast(CapturedOutput output) {
        startWithoutServer();

        assertThat(output)
                .contains("The connection to http://127.0.0.1:1 failed: nothing accepts connections there")
                .contains("There are no saved flows either, because this application saves them nowhere")
                .containsSubsequence(
                        "Action:",
                        "Check that guardian-server is running, that guardian.server-url is its address",
                        "set guardian.configuration.file to a file that is still there after a restart",
                        "or connect a Redis with guardian.redis.host",
                        "Only for development: with guardian.configuration.required=false",
                        "All requests then pass UNCHECKED")
                .doesNotContain("guardian.server-url uses http")
                .doesNotContain(WRONG_SECRET);
    }

    @Test
    void whenConfiguredFileIsNotThereYet_thenMessageSaysSo(CapturedOutput output, @TempDir Path directory) {
        Path file = directory.resolve("guardian.json");

        startWithoutServer("guardian.configuration.file=" + file);

        assertThat(output)
                .contains("guardian.configuration.file is " + file + ", but this file does not exist yet")
                .contains("Guardian saves the flows as soon as guardian-server has answered once")
                .contains("Check that " + file + " is still there after a restart")
                .doesNotContain("saves them nowhere", "set guardian.configuration.file to");
    }

    @Test
    void whenConfiguredFileIsDamaged_thenMessagePointsToTheReason(CapturedOutput output, @TempDir Path directory)
            throws IOException {
        Path file = Files.writeString(directory.resolve("guardian.json"), "damaged");

        startWithoutServer("guardian.configuration.file=" + file);

        assertThat(output)
                .contains("The saved configuration in " + file + " cannot be used. ")
                .contains("guardian.configuration.file is " + file + ", but this file cannot be used")
                .doesNotContain("does not exist yet");
    }

    @Test
    void whenRedisHasNoFlows_thenMessageNamesIt(CapturedOutput output) {
        startWithoutServer("guardian.redis.url=redis://127.0.0.1:1");

        assertThat(output)
                .contains("The saved configuration in the Redis of Guardian cannot be used. ")
                .contains("The Redis of Guardian has none that can be used")
                .doesNotContain("saves them nowhere", "guardian.configuration.file is");
    }

    private static void startWithoutServer(String... properties) {
        startApplication(Stream.concat(
                        Stream.of(
                                "guardian.server-url=http://127.0.0.1:1",
                                "guardian.service-name=booking-service",
                                "guardian.credential-id=42",
                                "guardian.credential-secret=" + WRONG_SECRET,
                                "guardian.keys.k1=" + TestApplication.randomKey(),
                                "guardian.configuration.startup-timeout=0s"),
                        Stream.of(properties))
                .toArray(String[]::new));
    }

    @Test
    void whenServerUrlUsesHttp_thenLogSaysWhyThisIsRisky(CapturedOutput output) {
        startApplication(
                "guardian.server-url=http://guardian.invalid",
                "guardian.service-name=booking-service",
                "guardian.credential-id=42",
                "guardian.credential-secret=" + WRONG_SECRET,
                "guardian.keys.k1=" + TestApplication.randomKey(),
                "guardian.configuration.startup-timeout=0s");

        assertThat(output)
                .contains("guardian.server-url uses http.")
                .contains("The connection to http://guardian.invalid failed: the host name is unknown");
    }

    private static void startApplication(String... properties) {
        String[] arguments = Stream.concat(Stream.of("server.port=0"), Stream.of(properties))
                .map(property -> "--" + property)
                .toArray(String[]::new);
        assertThat(catchThrowable(() -> SpringApplication.run(Application.class, arguments)))
                .isNotNull();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Application {}
}

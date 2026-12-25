package io.github.prottayray.guardian.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.spring.TestApplication;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The application shows everything it can, and the secret still stays hidden. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.endpoints.web.exposure.include=*",
            "management.endpoint.env.show-values=always",
            "management.endpoint.configprops.show-values=always",
            "logging.level.root=debug"
        })
// Without this, the application keeps running next to the other tests.
@DirtiesContext
class SecretExposureTest {

    private static final String KEY = TestApplication.randomKey();
    private static final FakeGuardianServer SERVER = startServer();

    @LocalServerPort
    private int port;

    @Autowired
    private GuardianProperties properties;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("guardian.server-url", SERVER::url);
        registry.add("guardian.service-name", () -> FakeGuardianServer.SERVICE_NAME);
        registry.add("guardian.credential-id", () -> FakeGuardianServer.CREDENTIAL_ID);
        registry.add("guardian.credential-secret", () -> FakeGuardianServer.SECRET);
        registry.add("guardian.keys.k1", () -> KEY);
    }

    @AfterAll
    static void stopServer() {
        SERVER.close();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "env",
                "env/guardian.credential-secret",
                "env/guardian.keys.k1",
                "configprops",
                "configprops/guardian",
                "beans"
            })
    void whenEndpointShowsAllValues_thenSecretIsHidden(String endpoint) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/" + endpoint))
                .build();

        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isNotEmpty().doesNotContain(FakeGuardianServer.SECRET, KEY);
    }

    @Test
    void whenPropertiesArePrinted_thenSecretIsHidden(CapturedOutput output) {
        assertThat(properties.toString()).contains(SERVER.url()).doesNotContain(FakeGuardianServer.SECRET, KEY);
        assertThat(output).doesNotContain(FakeGuardianServer.SECRET, KEY);
    }

    private static FakeGuardianServer startServer() {
        try {
            return FakeGuardianServer.start();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Application {}
}

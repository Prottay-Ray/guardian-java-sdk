package io.github.prottayray.guardian.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Any;
import io.github.prottayray.guardian.core.internal.expression.ExpressionCompiler;
import io.github.prottayray.guardian.core.internal.expression.ExpressionKind;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Test;

/** An application can use its own versions of the libraries that CEL needs. */
class BundledLibrariesTest {

    @Test
    void whenApplicationHasOldProtobuf_thenExpressionsStillWork() throws Exception {
        assertThat(Any.class.getPackage().getName()).isEqualTo("com.google.protobuf");

        Object result = new ExpressionCompiler()
                .compile(ExpressionKind.REQUEST_MATCHER, "request.path.matches('^/pay[a-z]+$')")
                .evaluate(Map.of("request", Map.of("path", "/payments")));

        assertThat(result).isEqualTo(true);
    }

    @Test
    void whenJarIsBuilt_thenItContainsOnlyPackagesOfGuardian() throws IOException, URISyntaxException {
        Path jar = Path.of(ExpressionCompiler.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());

        try (JarFile file = new JarFile(jar.toFile())) {
            assertThat(file.stream().map(ZipEntry::getName).filter(name -> name.endsWith(".class")))
                    .isNotEmpty()
                    .allSatisfy(name -> assertThat(name).startsWith("io/github/prottayray/guardian/core/internal/"));
        }
    }
}

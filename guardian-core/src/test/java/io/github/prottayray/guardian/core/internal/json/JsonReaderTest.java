package io.github.prottayray.guardian.core.internal.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonReaderTest {

    @Test
    void whenJsonIsRead_thenIntegersAreLongAndFractionsAreDouble() throws JsonException {
        assertThat(read("{\"id\": 5, \"price\": 5.5, \"tags\": [\"a\", true, null], \"nested\": {}}"))
                .isEqualTo(Map.of("id", 5L, "price", 5.5, "tags", Arrays.asList("a", true, null), "nested", Map.of()));
        assertThat(read("[1]")).isEqualTo(List.of(1L));
        assertThat(read("null")).isNull();
    }

    @Test
    void whenIntegerHasMoreThan64Bits_thenItKeepsItsValue() throws JsonException {
        assertThat(read("9223372036854775807")).isEqualTo(Long.MAX_VALUE);
        assertThat(read("9223372036854775808")).isEqualTo(new BigInteger("9223372036854775808"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "{", "{\"id\": 1} {\"id\": 2}", "{\"id\": 1, \"id\": 2}", "{'id': 1}", "secret"})
    void whenTextIsNotOneValidValue_thenItIsRejected(String text) {
        assertThatExceptionOfType(JsonException.class).isThrownBy(() -> read(text));
    }

    @Test
    void whenTextIsInvalid_thenMessageDoesNotRepeatIt() {
        assertThatExceptionOfType(JsonException.class)
                .isThrownBy(() -> read("{\"card\": my-private-number}"))
                .withMessage("Invalid JSON at line 1, column 13")
                .withNoCause();
    }

    @Test
    void whenTextIsUtf16_thenItIsReadLikeSpringDoes() throws JsonException {
        assertThat(JsonReader.read("{\"id\": 9}".getBytes(StandardCharsets.UTF_16BE)))
                .isEqualTo(Map.of("id", 9L));
    }

    private static Object read(String text) throws JsonException {
        return JsonReader.read(text.getBytes(StandardCharsets.UTF_8));
    }
}

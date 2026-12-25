package io.github.prottayray.guardian.core.internal.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class JsonObjectTest {

    @Test
    void whenValuesHaveTheRightType_thenTheyAreConverted() throws JsonException {
        JsonObject object = read("{\"a\": 1, \"b\": [\"x\", \"y\"], \"c\": null, \"d\": \"DAYS\"}");

        assertThat(object.required("a", JsonType.NUMBER)).isEqualTo(1);
        assertThat(object.required("b", JsonType.listOf(JsonType.TEXT))).isEqualTo(List.of("x", "y"));
        assertThat(object.optional("c", JsonType.TEXT)).isEmpty();
        assertThat(object.required("d", JsonType.constantOf(TimeUnit.class))).isEqualTo(TimeUnit.DAYS);
    }

    @Test
    void whenValueIsWrong_thenMessageNamesItsPlace() throws JsonException {
        JsonObject object = read("{\"stages\": [{}, {\"ttlMs\": \"long\", \"type\": \"NEW\", \"at\": \"noon\"}]}");
        JsonObject stage =
                object.required("stages", JsonType.listOf(JsonType.OBJECT)).get(1);

        assertFails(() -> stage.required("id", JsonType.NUMBER), "stages[1].id is missing");
        assertFails(() -> stage.required("ttlMs", JsonType.NUMBER), "stages[1].ttlMs is not a 64-bit integer");
        assertFails(() -> stage.required("at", JsonType.TIME), "stages[1].at is not a time");
        assertFails(
                () -> stage.required("type", JsonType.constantOf(TimeUnit.class)),
                "stages[1].type has the unknown value NEW");
        assertFails(() -> read("[]"), "The JSON value is not an object");
    }

    private static void assertFails(ThrowingCallable call, String message) {
        assertThatExceptionOfType(JsonException.class).isThrownBy(call).withMessage(message);
    }

    private static JsonObject read(String text) throws JsonException {
        return JsonObject.read(text.getBytes(StandardCharsets.UTF_8));
    }
}

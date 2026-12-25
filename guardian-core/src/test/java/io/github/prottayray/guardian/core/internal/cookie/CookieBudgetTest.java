package io.github.prottayray.guardian.core.internal.cookie;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CookieBudgetTest {

    private static final CookieSettings SETTINGS = new CookieSettings(null, false, 1_000, 2_000);

    @Test
    void whenEverythingFits_thenNothingElseChanges() {
        assertThat(fit(Map.of("guardian-2", text(400)), 900, set("guardian-1", 400)))
                .containsExactly("Set guardian-1");
    }

    @Test
    void whenAllCookiesAreTooLargeTogether_thenTheLargestOtherOneIsRemovedFirst() {
        Map<String, String> existing =
                Map.of("guardian-1", text(300), "guardian-2", text(200), "guardian-3", text(400));

        assertThat(fit(existing, 1_000, set("guardian-1", 500))).containsExactly("Set guardian-1", "Remove guardian-3");
    }

    @Test
    void whenApplicationHasLargeHeaders_thenCookiesOfOtherFlowsAreRemoved() {
        // 1,400 characters belong to the application.
        assertThat(fit(Map.of("guardian-2", text(288)), 1_700, set("guardian-1", 400)))
                .containsExactly("Set guardian-1", "Remove guardian-2");
    }

    @Test
    void whenNextRequestWouldStillBeTooLarge_thenCookieIsNotSetAndTheOldOneIsRemoved() {
        assertThat(fit(Map.of("guardian-1", text(88)), 1_900, set("guardian-1", 400)))
                .containsExactly("Remove guardian-1");
    }

    @Test
    void whenSeveralNewCookiesDoNotFit_thenTheSmallOneIsStillSet() {
        assertThat(fit(Map.of(), 1_500, set("guardian-1", 400), set("guardian-2", 200)))
                .containsExactly("Remove guardian-1", "Set guardian-2");
    }

    @Test
    void whenCookieIsOnlyRemoved_thenOthersStayAlsoWhenHeadersAreLarge() {
        assertThat(fit(
                        Map.of("guardian-1", text(10), "guardian-2", text(10)),
                        5_000,
                        CookieChange.remove("guardian-1")))
                .containsExactly("Remove guardian-1");
    }

    private static List<String> fit(Map<String, String> existing, long headersSize, CookieChange... changes) {
        return CookieBudget.fit(SETTINGS, new RequestCookies(existing, headersSize), List.of(changes), new LimitedLog())
                .stream()
                .map(CookieChange::toString)
                .toList();
    }

    private static CookieChange set(String name, int length) {
        return new CookieChange(name, text(length), Duration.ofMinutes(1));
    }

    private static String text(int length) {
        return "x".repeat(length);
    }
}

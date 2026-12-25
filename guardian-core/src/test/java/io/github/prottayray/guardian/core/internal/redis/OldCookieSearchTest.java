package io.github.prottayray.guardian.core.internal.redis;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import java.util.Optional;
import java.util.Random;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

/**
 * Searches through many random flows for an order of requests in which a stage next to Redis counts twice. Decision 27
 * explains the rules. The real scripts run, only without a real Redis.
 *
 * <p>For a longer search: {@code ./gradlew :guardian-core:test --tests '*OldCookieSearchTest' -PsearchFlows=20000}
 */
class OldCookieSearchTest {

    private static final int FLOWS = Integer.getInteger("guardian.searchFlows", 300);
    private static final int ATTACKS_PER_FLOW = 30;
    private static final long SEED = Long.getLong("guardian.searchSeed", 27);

    private final Logger log = (Logger) LoggerFactory.getLogger("io.github.prottayray.guardian");
    private int counted;

    @BeforeEach
    void silenceLog() {
        log.setLevel(Level.OFF);
    }

    @AfterEach
    void restoreLog() {
        log.setLevel(null);
    }

    @Test
    void whenRequestsComeInAnyOrder_thenNoStageNextToRedisCountsTwice() {
        assertThat(search(FLOWS, UnaryOperator.identity())).isEmpty();
        assertThat(counted).isGreaterThan(FLOWS * ATTACKS_PER_FLOW);
    }

    /** Without these, a search that finds nothing would say nothing. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
                    the visit number is not compared | (redis.call('GET', KEYS[3]) or '0') ~= ARGV | nil == ARGV
                    the stay in the cookie has no end | tonumber(now) >= tonumber(ARGV[5]) | false
                    the marker ends with the run | redis.call('PTTL', KEYS[3]), 1 | 1
                    a lost lock is not noticed | if owner ~= ARGV[1] | if false
                    """)
    void whenRuleIsMissing_thenSearchFindsTheAttack(String name, String rule, String replacement) {
        Optional<String> attack = search(FLOWS * 10, script -> script.replace(rule, replacement));

        assertThat(attack).as(name).isPresent();
    }

    private Optional<String> search(int flows, UnaryOperator<String> change) {
        for (int number = 0; number < flows; number++) {
            Random random = new Random(SEED + number);
            RandomFlow flow = RandomFlow.create(random);
            World world = new World(flow.toFlow());
            world.redis.change = change;
            Attacker attacker = new Attacker(flow, world, random);
            for (int i = 0; i < ATTACKS_PER_FLOW; i++) {
                Optional<String> attack = attacker.attack();
                if (attack.isPresent()) {
                    return attack;
                }
            }
            counted += attacker.counted;
        }
        return Optional.empty();
    }
}

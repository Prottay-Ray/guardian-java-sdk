package io.github.prottayray.guardian.core.internal.log;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

class LimitedLogTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(LimitedLogTest.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final LimitedLog log = new LimitedLog();

    @BeforeEach
    void readLog() {
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void stopReadingLog() {
        logger.detachAppender(lines);
        log.close();
    }

    @Test
    void whenTheSameHappensAgainAndAgain_thenTheFirstLinesAndTheNumberOfOthersAreWritten() {
        for (int i = 0; i < 100; i++) {
            log.write(logger, Level.WARN, "a kind", "line {} " + i);
        }
        log.write(logger, Level.ERROR, "something new");

        assertThat(messages())
                .containsExactly("line {} 0", "line {} 1", "line {} 2", "line {} 3", "line {} 4", "something new");
        lines.list.clear();
        log.summarize();
        assertThat(messages()).containsExactly("95 more times in the last minute: a kind");
        assertThat(lines.list.get(0).getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);

        log.summarize();
        log.write(logger, Level.WARN, "a kind", "a new minute");
        assertThat(messages()).hasSize(2).last().isEqualTo("a new minute");
    }

    @Test
    void whenDefectHappensAgainAndAgain_thenOnlyTheFirstLineHasTheStackTrace() {
        for (int i = 0; i < 100; i++) {
            log.writeDefect(logger, "It failed", new IllegalStateException("private " + i));
        }

        assertThat(lines.list).hasSize(LimitedLog.LINES_PER_MINUTE);
        assertThat(lines.list.get(0).getThrowableProxy()).isNotNull();
        assertThat(lines.list.subList(1, LimitedLog.LINES_PER_MINUTE))
                .allSatisfy(line -> assertThat(line.getThrowableProxy()).isNull());
        assertThat(messages())
                .allSatisfy(message -> assertThat(message)
                        .startsWith("It failed: java.lang.IllegalStateException at ")
                        .doesNotContain("private"));
    }

    @Test
    void whenDefectsDiffer_thenEachIsSeenAtOnce() {
        for (int i = 0; i < 100; i++) {
            log.writeDefect(logger, "It failed", new IllegalStateException());
        }
        lines.list.clear();

        log.writeDefect(logger, "It failed", new IllegalArgumentException());

        assertThat(lines.list)
                .singleElement()
                .satisfies(line -> assertThat(line.getThrowableProxy()).isNotNull());
    }

    // It runs in the background, and nothing would start it again.
    @Test
    void whenSummaryCannotBeWritten_thenTheOthersStillAre() {
        Logger other = (Logger) LoggerFactory.getLogger("other");
        other.addAppender(lines);
        Logger broken = (Logger) LoggerFactory.getLogger("broken");
        AppenderBase<ILoggingEvent> failing = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void doAppend(ILoggingEvent event) {
                if (event.getFormattedMessage().contains("more times")) {
                    throw new NoSuchMethodError("This is a defect");
                }
            }
        };
        broken.addAppender(failing);
        for (int i = 0; i < 100; i++) {
            log.write(logger, Level.WARN, "a kind");
            log.write(broken, Level.WARN, "a kind");
            log.write(other, Level.WARN, "a kind");
        }

        assertThatCode(log::summarize).doesNotThrowAnyException();

        assertThat(messages())
                .filteredOn(message -> message.contains("more times"))
                .hasSize(2);
        broken.detachAppender(failing);
        other.detachAppender(lines);
    }

    // As if a kind contained something that a client can choose.
    @Test
    void whenThereAreTooManyKinds_thenLogAndMemoryStayLimitedAnyway() {
        for (int i = 0; i < 10 * LimitedLog.MAX_KINDS; i++) {
            log.write(logger, Level.WARN, "kind " + i);
        }

        assertThat(messages()).hasSize(LimitedLog.MAX_KINDS + LimitedLog.LINES_PER_MINUTE);
        log.close();
        assertThat(messages()).last().asString().endsWith("more times in the last minute: Many different messages");
    }

    private List<String> messages() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}

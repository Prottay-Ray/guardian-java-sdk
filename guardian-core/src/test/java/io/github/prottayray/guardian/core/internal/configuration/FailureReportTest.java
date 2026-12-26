package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class FailureReportTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(FailureReport.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final FailureReport report = new FailureReport(Duration.ofSeconds(30));

    @BeforeEach
    void listenToLog() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void restoreLog() {
        logger.detachAppender(logs);
    }

    @Test
    void whenServerIsOnlyBusyAtTheFirstRefresh_thenThereIsNoWarning() {
        report.startSucceeded();
        report.refreshFailed(failure(Reason.UNAVAILABLE), true);
        report.refreshSucceeded();

        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO);
    }

    @Test
    void whenServerStaysBusyAfterTheStart_thenTheSecondRefreshWarnsOnce() {
        report.startSucceeded();
        report.refreshFailed(failure(Reason.UNAVAILABLE), true);
        report.refreshFailed(failure(Reason.UNAVAILABLE), true);
        report.refreshFailed(failure(Reason.UNAVAILABLE), true);

        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO, Level.WARN);
    }

    @Test
    void whenLaterRefreshOrAnotherReasonFails_thenThereIsWarningAtOnce() {
        report.startSucceeded();
        report.refreshFailed(failure(Reason.REJECTED), true);
        report.refreshSucceeded();
        report.refreshFailed(failure(Reason.UNAVAILABLE), true);

        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.INFO, Level.WARN);
    }

    private static ConfigurationLoadException failure(Reason reason) {
        return new ConfigurationLoadException(reason, "guardian-server answered with status 429");
    }
}

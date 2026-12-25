package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import org.springframework.context.SmartLifecycle;

/** Loads the first configuration before the web server accepts requests, and stops refreshing after it stopped. */
final class ConfigurationLifecycle implements SmartLifecycle {

    // Spring Boot starts the web server in the phase DEFAULT_PHASE - 2048, and stops it in the opposite order.
    private static final int BEFORE_WEB_SERVER = DEFAULT_PHASE - 4096;

    private final ConfigurationRefresher refresher;
    private volatile boolean running;

    ConfigurationLifecycle(ConfigurationRefresher refresher) {
        this.refresher = refresher;
    }

    @Override
    public void start() {
        try {
            refresher.start();
            running = true;
        } catch (ConfigurationLoadException exception) {
            throw new ConfigurationStartupException(exception);
        }
    }

    @Override
    public void stop() {
        refresher.close();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return BEFORE_WEB_SERVER;
    }
}

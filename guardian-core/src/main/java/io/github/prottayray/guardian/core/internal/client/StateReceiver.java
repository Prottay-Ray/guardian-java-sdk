package io.github.prottayray.guardian.core.internal.client;

/** Gets what this instance reports about itself. */
@FunctionalInterface
public interface StateReceiver {

    /**
     * Sends a report.
     *
     * @return false when the receiver does not understand it, so that sending the same again would not help
     */
    boolean receive(String json) throws ConfigurationLoadException;
}

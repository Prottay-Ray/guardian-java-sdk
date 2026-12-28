package io.github.prottayray.guardian.core.internal.client;

@FunctionalInterface
public interface StateReceiver {

    // Returns false when the receiver does not understand it, so that sending the same again would not help.
    boolean receive(String json) throws ConfigurationLoadException;
}

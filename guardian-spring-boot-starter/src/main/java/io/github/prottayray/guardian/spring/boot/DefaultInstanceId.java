package io.github.prottayray.guardian.spring.boot;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

/** Names an instance after its host. A random suffix tells instances on the same host apart. */
final class DefaultInstanceId {

    private static final int SUFFIX_LENGTH = 8;
    private static final int LONGEST_HOST_NAME = 100;

    private DefaultInstanceId() {}

    static String create() {
        return hostName() + "-" + UUID.randomUUID().toString().substring(0, SUFFIX_LENGTH);
    }

    private static String hostName() {
        try {
            String name = InetAddress.getLocalHost().getHostName().replaceAll("[^A-Za-z0-9._-]", "-");
            return name.substring(0, Math.min(name.length(), LONGEST_HOST_NAME));
        } catch (UnknownHostException exception) {
            return "unknown-host";
        }
    }
}

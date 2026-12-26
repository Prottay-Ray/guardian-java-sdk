package io.github.prottayray.guardian.fixture;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Passes connections on to a server, and breaks them in the ways of a real network. */
public final class BrokenNetwork implements AutoCloseable {

    private static final int BUFFER_BYTES = 8_192;
    private static final int WAITING_CONNECTIONS = 50;

    private final AtomicInteger connections = new AtomicInteger();
    private final ServerSocket entrance;
    private volatile InetSocketAddress server;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Set<Socket> dead = ConcurrentHashMap.newKeySet();
    private volatile long delayMs;
    private volatile boolean swallowing;
    private volatile boolean refusing;

    /** Opens a port on this computer that leads to the server. */
    public BrokenNetwork(String host, int port) throws IOException {
        this.server = new InetSocketAddress(host, port);
        this.entrance = new ServerSocket(0, WAITING_CONNECTIONS, InetAddress.getLoopbackAddress());
        start(this::accept);
    }

    /** How many connections were opened. */
    public int connections() {
        return connections.get();
    }

    public int port() {
        return entrance.getLocalPort();
    }

    /** Works as it should, for new connections and for those that are not dead yet. */
    public void repair() {
        delayMs = 0;
        swallowing = false;
        refusing = false;
    }

    /** Leads new connections to another server, as a changed name does. The others stay. */
    public void leadTo(String host, int port) {
        server = new InetSocketAddress(host, port);
    }

    /** Every answer takes longer. */
    public void delay(long milliseconds) {
        delayMs = milliseconds;
    }

    /** Swallows everything on the connections that exist now, for good. Nobody is told. New ones work. */
    public void killSilently() {
        dead.addAll(sockets);
    }

    /** Swallows everything on all connections. */
    public void swallow() {
        swallowing = true;
    }

    /** Closes all connections, and every new one at once. */
    public void cut() {
        refusing = true;
        sockets.forEach(BrokenNetwork::closeQuietly);
    }

    private void accept() {
        while (!entrance.isClosed()) {
            try {
                Socket client = entrance.accept();
                connections.incrementAndGet();
                if (refusing) {
                    closeQuietly(client);
                    continue;
                }
                Socket behind = new Socket(server.getAddress(), server.getPort());
                client.setTcpNoDelay(true);
                behind.setTcpNoDelay(true);
                sockets.add(client);
                sockets.add(behind);
                start(() -> copy(client, behind, false));
                start(() -> copy(behind, client, true));
            } catch (IOException exception) {
                // The test ended, or the server is gone. The next connection may work.
                continue;
            }
        }
    }

    private void copy(Socket from, Socket to, boolean isAnswer) {
        byte[] buffer = new byte[BUFFER_BYTES];
        try (from;
                to;
                InputStream input = from.getInputStream();
                OutputStream output = to.getOutputStream()) {
            for (int size = input.read(buffer); size >= 0; size = input.read(buffer)) {
                if (isAnswer && delayMs > 0) {
                    Thread.sleep(delayMs);
                }
                if (!swallowing && !dead.contains(from)) {
                    output.write(buffer, 0, size);
                }
            }
        } catch (IOException exception) {
            // One side is gone, so the other one is closed too.
            return;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void start(Runnable task) {
        Thread thread = new Thread(task, "broken-network");
        thread.setDaemon(true);
        thread.start();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException exception) {
            // It is closed already.
            return;
        }
    }

    @Override
    public void close() throws IOException {
        entrance.close();
        sockets.forEach(BrokenNetwork::closeQuietly);
    }
}

package io.github.prottayray.guardian.spring.measurement;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** One connection that stays open. Much simpler than a real client, so that it hardly needs any of the computer. */
final class Connection implements AutoCloseable {

    private static final int TIMEOUT_MS = 30_000;

    private final Socket socket = new Socket();
    private final InputStream input;

    Connection(int port) throws IOException {
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(TIMEOUT_MS);
        socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), TIMEOUT_MS);
        input = new BufferedInputStream(socket.getInputStream());
    }

    Answer send(String method, String path, String cookie, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String head = method + " " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                + (cookie.isEmpty() ? "" : "Cookie: " + cookie + "\r\n")
                + "Content-Length: " + body.length + "\r\n\r\n";
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.writeBytes(head.getBytes(StandardCharsets.UTF_8));
        request.writeBytes(body);
        socket.getOutputStream().write(request.toByteArray());
        return readAnswer();
    }

    /** Sends only a part of the body, or does not wait for the answer. */
    void sendAndHangUp(String path) throws IOException {
        String head = "POST " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                + "Content-Length: 10\r\n\r\n{}" + (System.nanoTime() % 2 == 0 ? "        " : "");
        socket.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
    }

    private Answer readAnswer() throws IOException {
        int status = Integer.parseInt(readLine().split(" ")[1]);
        Map<String, String> cookies = new TreeMap<>();
        int length = 0;
        boolean isChunked = false;
        for (String line = readLine(); !line.isEmpty(); line = readLine()) {
            String[] header = line.split(": ?", 2);
            switch (header[0].toLowerCase(Locale.ROOT)) {
                case "content-length" -> length = Integer.parseInt(header[1]);
                case "transfer-encoding" -> isChunked = true;
                case "set-cookie" -> {
                    String[] cookie = header[1].split(";", 2)[0].split("=", 2);
                    cookies.put(cookie[0], cookie[1]);
                }
                default -> {
                    // Nothing to do with the other headers.
                }
            }
        }
        return new Answer(status, cookies, new String(readBody(isChunked, length), StandardCharsets.UTF_8));
    }

    private byte[] readBody(boolean isChunked, int length) throws IOException {
        if (!isChunked) {
            return input.readNBytes(length);
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int size;
        do {
            size = Integer.parseInt(readLine(), 16);
            body.writeBytes(input.readNBytes(size));
            readLine();
        } while (size > 0);
        return body.toByteArray();
    }

    private String readLine() throws IOException {
        StringBuilder line = new StringBuilder();
        for (int next = input.read(); next != '\n'; next = input.read()) {
            if (next < 0) {
                throw new EOFException("The application closed the connection");
            }
            if (next != '\r') {
                line.append((char) next);
            }
        }
        return line.toString();
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }

    /** An answer with the cookies that it sets. */
    record Answer(int status, Map<String, String> cookies, String body) {

        String cookieHeader() {
            StringBuilder header = new StringBuilder();
            cookies.forEach((name, value) -> header.append(header.isEmpty() ? "" : "; ")
                    .append(name)
                    .append('=')
                    .append(value));
            return header.toString();
        }
    }
}

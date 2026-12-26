package io.github.prottayray.guardian.core.internal.client;

import java.net.URI;
import java.net.http.HttpHeaders;

/** A complete answer of guardian-server, or of whatever is at its address. The body is unpacked. */
record ServerAnswer(URI uri, int status, HttpHeaders headers, byte[] body) {}

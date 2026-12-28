package io.github.prottayray.guardian.spring.internal;

// In bytes. request is what expressions can read, and response what is held back until the run is saved.
public record BodyLimits(int request, int response) {}

package io.github.prottayray.guardian.core.internal.run;

// The text is for the log, with names and IDs but without values.
public record Problem(Rule rule, String text) {}

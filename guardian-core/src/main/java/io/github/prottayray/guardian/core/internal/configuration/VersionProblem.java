package io.github.prottayray.guardian.core.internal.configuration;

// The text is for the log, and names the stage if one is the reason.
public record VersionProblem(Kind kind, String text) {

    // guardian-server gets these names, and the console shows people what they mean.
    public enum Kind {
        NOT_LOADED,
        RULE_UNKNOWN,
        EXPRESSION_INVALID,
        VERSION_INVALID
    }
}

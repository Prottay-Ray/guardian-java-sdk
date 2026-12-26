package io.github.prottayray.guardian.core.internal.configuration;

/**
 * Why a delivered version cannot be used.
 *
 * @param text for the log. Names the stage, if one is the reason
 */
public record VersionProblem(Kind kind, String text) {

    /** guardian-server gets these names, and the console shows people what they mean. */
    public enum Kind {
        /** It was not delivered yet. */
        NOT_LOADED,
        /** It needs a rule that this version of the SDK does not know. */
        RULE_UNKNOWN,
        EXPRESSION_INVALID,
        /** For example a field that is missing. */
        VERSION_INVALID
    }
}

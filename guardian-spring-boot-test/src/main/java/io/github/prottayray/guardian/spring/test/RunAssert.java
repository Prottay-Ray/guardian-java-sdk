package io.github.prottayray.guardian.spring.test;

import io.github.prottayray.guardian.core.internal.request.ContextValues;
import io.github.prottayray.guardian.spring.test.internal.RunState;
import org.assertj.core.api.AbstractAssert;

/** Says where the run of a user has to be, and what it has to contain. */
// They read like a sentence, as in all assertions of AssertJ.
@SuppressWarnings("PMD.LinguisticNaming")
public final class RunAssert extends AbstractAssert<RunAssert, TestUser> {

    private final RunState state;

    /** Only for {@link TestUser}. Tests write {@code assertThat(user)}. */
    public RunAssert(TestUser user, RunState state) {
        super(user, RunAssert.class);
        this.state = state;
    }

    /** The run exists, and this is the last stage that was done. */
    public RunAssert isAt(String stage) {
        String mistake = state.problemWithStage(stage);
        if (mistake != null) {
            throw failure("%s", mistake);
        }
        if (!stage.equals(state.stage())) {
            throw failure("%s", "Expected the run at stage \"" + stage + "\", but " + state.describe());
        }
        return this;
    }

    /** The user has no run: none was started, or it has ended or expired. */
    public RunAssert hasNoRun() {
        if (state.stage() != null) {
            throw failure("%s", "Expected no run, but " + state.describe());
        }
        return this;
    }

    /** The context of the run has this value. */
    public RunAssert hasValue(String name, Object value) {
        requireRun();
        Object expected = ContextValues.toStored(name, value);
        Object actual = state.context().get(name);
        if (!expected.equals(actual)) {
            throw failure(
                    "%s",
                    "Expected the value \"" + name + "\" to be " + show(expected) + ", but "
                            + (actual == null
                                    ? "it is missing. The run has the values "
                                            + state.context().keySet()
                                    : "it is " + show(actual)));
        }
        return this;
    }

    /** There is a run, but its context does not have a value with this name. */
    public RunAssert hasNoValue(String name) {
        requireRun();
        Object actual = state.context().get(name);
        if (actual != null) {
            throw failure("%s", "Expected no value \"" + name + "\", but it is " + show(actual));
        }
        return this;
    }

    private void requireRun() {
        if (state.stage() == null) {
            throw failure("%s", "Expected a run, but " + state.describe());
        }
    }

    // The type makes the difference between 5 and "5" visible.
    private static String show(Object value) {
        return value instanceof String
                ? "\"" + value + "\""
                : value + " (" + value.getClass().getSimpleName() + ")";
    }
}

package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.request.ContextValues;
import io.github.prottayray.guardian.spring.test.RunAssert;
import org.assertj.core.api.WritableAssertionInfo;
import org.assertj.core.description.Description;

/** Compares the state of a run with what a test expects. */
final class StateAssert implements RunAssert {

    private final RunState state;
    private final WritableAssertionInfo info = new WritableAssertionInfo();

    StateAssert(RunState state) {
        this.state = state;
    }

    @Override
    public RunAssert describedAs(Description description) {
        info.description(description);
        return this;
    }

    @Override
    public RunAssert isAt(String stage) {
        String mistake = state.problemWithStage(stage);
        if (mistake != null) {
            throw failure(mistake);
        }
        if (!stage.equals(state.stage())) {
            throw failure("Expected the run at stage \"" + stage + "\", but " + state.describe());
        }
        return this;
    }

    @Override
    public RunAssert hasNoRun() {
        if (state.stage() != null) {
            throw failure("Expected no run, but " + state.describe());
        }
        return this;
    }

    @Override
    public RunAssert hasValue(String name, Object value) {
        requireRun();
        Object expected = ContextValues.toStored(name, value);
        Object actual = state.context().get(name);
        if (!expected.equals(actual)) {
            throw failure("Expected the value \"" + name + "\" to be " + show(expected) + ", but "
                    + (actual == null
                            ? "it is missing. The run has the values "
                                    + state.context().keySet()
                            : "it is " + show(actual)));
        }
        return this;
    }

    @Override
    public RunAssert hasNoValue(String name) {
        requireRun();
        Object actual = state.context().get(name);
        if (actual != null) {
            throw failure("Expected no value \"" + name + "\", but it is " + show(actual));
        }
        return this;
    }

    // As all assertions of AssertJ write it.
    private AssertionError failure(String problem) {
        String description = info.descriptionText();
        return new AssertionError(description.isEmpty() ? problem : "[" + description + "] " + problem);
    }

    private void requireRun() {
        if (state.stage() == null) {
            throw failure("Expected a run, but " + state.describe());
        }
    }

    // The type makes the difference between 5 and "5" visible.
    private static String show(Object value) {
        return value instanceof String
                ? "\"" + value + "\""
                : value + " (" + value.getClass().getSimpleName() + ")";
    }
}

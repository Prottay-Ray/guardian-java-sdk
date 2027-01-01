package io.github.prottayray.guardian.spring.test;

import org.assertj.core.api.Descriptable;

/**
 * Says where the run of a user has to be, and what it has to contain. Tests get it from {@code assertThat(user)}. A later
 * version can add methods.
 */
// They read like a sentence, as in all assertions of AssertJ.
@SuppressWarnings("PMD.LinguisticNaming")
public interface RunAssert extends Descriptable<RunAssert> {

    /** The run exists, and this is the last stage that was done. */
    RunAssert isAt(String stage);

    /** The user has no run: none was started, or it has ended or expired. */
    RunAssert hasNoRun();

    /** The context of the run has this value. */
    RunAssert hasValue(String name, Object value);

    /** There is a run, but its context does not have a value with this name. */
    RunAssert hasNoValue(String name);
}

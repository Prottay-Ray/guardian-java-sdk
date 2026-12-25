package io.github.prottayray.guardian.spring.test;

/** Creates the users of a test. Every test with Guardian has a bean of this type. */
@FunctionalInterface
public interface GuardianTester {

    /** Creates a user who has not started any flow. Users do not affect each other, so tests can run in parallel. */
    TestUser newUser();
}

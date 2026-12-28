package io.github.prottayray.guardian.spring.internal;

public interface TimeListener {

    // For an application without metrics.
    TimeListener NONE = new TimeListener() {

        @Override
        public void worked(Step step, long nanoseconds) {}

        @Override
        public void askedRedis(boolean succeeded, long nanoseconds) {}
    };

    enum Step {
        // Finding out that the request belongs to no flow.
        MATCH,
        // Checking a request that belongs to a flow, before the application handles it.
        CHECK,
        // Moving the runs on, after the application handled it.
        SAVE
    }

    void worked(Step step, long nanoseconds);

    void askedRedis(boolean succeeded, long nanoseconds);
}

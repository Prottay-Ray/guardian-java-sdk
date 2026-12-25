package io.github.prottayray.guardian.spring.internal;

/** Hears how long Guardian takes. */
public interface TimeListener {

    /** For an application without metrics. */
    TimeListener NONE = new TimeListener() {

        @Override
        public void worked(Step step, long nanoseconds) {
            // Nobody wants to know.
        }

        @Override
        public void askedRedis(boolean succeeded, long nanoseconds) {
            // Nobody wants to know.
        }
    };

    /** What Guardian does for a request. */
    enum Step {
        /** Finding out that the request belongs to no flow. */
        MATCH,
        /** Checking a request that belongs to a flow, before the application handles it. */
        CHECK,
        /** Moving the runs on, after the application handled it. */
        SAVE
    }

    /** Guardian worked on a request. */
    void worked(Step step, long nanoseconds);

    /** A request waited for Redis. */
    void askedRedis(boolean succeeded, long nanoseconds);
}

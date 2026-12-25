package io.github.prottayray.guardian.spring.test.internal;

/** Explains to somebody whose assertion failed what happened to the last request of a user. */
final class LastRequest {

    private volatile boolean arrived;
    // Empty when it was not refused.
    private volatile String refusal = "";

    /** What was wrong with the request before does not matter any more. */
    void arrives() {
        arrived = true;
        refusal = "";
    }

    void isRefused(String reason) {
        refusal = reason;
    }

    /** Empty when there is nothing to say. */
    String hint() {
        if (!refusal.isEmpty()) {
            return "Guardian did not count the last request of this user: " + refusal;
        }
        return arrived
                ? ""
                : "No request of this user came to Guardian. Requests have to send user.cookie(), and MockMvc has to use"
                        + " the filters of the application, as with @AutoConfigureMockMvc";
    }
}

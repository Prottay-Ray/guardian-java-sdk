package io.github.prottayray.guardian.spring;

import java.util.Optional;

/** One user's way through one flow. Only Guardian implements it, and a later version can add methods. */
public interface FlowRun {

    long flowId();

    /** The name of the flow in the console. It can change, and two flows can have the same one. */
    String flowName();

    /**
     * Returns a value of this run. See {@link FlowContext#get(String, Class)}.
     *
     * @throws IllegalArgumentException when the value has another type
     */
    <T> Optional<T> get(String key, Class<T> type);
}

package io.github.prottayray.guardian.spring;

/**
 * Hears about requests that flows refuse, for example to raise an alert. Declare any number of beans of this type.
 *
 * <p>One thread in the background calls them, one refusal after another. So they cannot change or delay a request, and
 * they do not know its user. When they are too slow, refusals are left out, and the log says so. To count refusals, use
 * the metric {@code guardian.requests}, which is always exact.
 */
@FunctionalInterface
public interface FlowRefusalListener {

    /** Is called once for each flow that refused a request, also when the flow is only monitored. */
    void onRefusal(FlowRefusal refusal);
}

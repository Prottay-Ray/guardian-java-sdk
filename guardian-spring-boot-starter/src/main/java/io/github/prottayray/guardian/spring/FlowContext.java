package io.github.prottayray.guardian.spring;

import java.util.List;
import java.util.Optional;

/**
 * Carries values from one request of a flow to the next ones, in the same service or in another one. For example,
 * booking-service stores the ID of a booking, and payment-service reads it when the same user pays. The services need no
 * shared table for this, and no call to each other. The user cannot read or change the values.
 *
 * <p>Inject it into a controller or a service:
 *
 * <pre>{@code
 * // While one service handles POST /bookings
 * flowContext.put("bookingId", booking.id());
 *
 * // While the same or another service handles POST /payments
 * long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
 * }</pre>
 *
 * <p>It belongs to the current request, and only the thread that handles this request can use it. When the request
 * belongs to no flow, {@code put} has no effect and {@code get} returns nothing, so the same code also works without
 * Guardian.
 *
 * <p>A flow that is not enforced never causes an exception here. What goes wrong is in the log then.
 *
 * <p>A later version can add methods. A test can replace it with a mock.
 */
public interface FlowContext {

    /**
     * Stores a value in every flow that the current request belongs to. It replaces an earlier value for this key.
     * Later requests see it when the current one succeeds, and when the stage keeps this key.
     *
     * <p>Call it before a step that cannot be undone, such as a payment, because it can fail.
     *
     * @param value a text, a boolean, a number, or a list or map of these
     * @throws IllegalArgumentException when the value has another type, or when it does not fit. The message says
     *     what to change
     */
    void put(String key, Object value);

    /**
     * Returns a value that this or an earlier request stored.
     *
     * @param type for example {@code String.class}, {@code Long.class} or {@code List.class}. Numbers are converted
     *     when this is possible without a loss
     * @throws IllegalArgumentException when the value has another type
     * @throws IllegalStateException when several flows of this request have different values. Use {@link #runs()} then
     */
    <T> Optional<T> get(String key, Class<T> type);

    /** The runs that the current request belongs to, one for each flow. Usually there is one, or none. */
    List<FlowRun> runs();
}

# Pass values on

Inject `FlowContext` to use a value from an earlier request. `Bookings`, `Payments` and the types of the bodies are yours:

```java
import io.github.prottayray.guardian.spring.FlowContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BookingController {

    private final FlowContext flowContext;
    private final Bookings bookings;
    private final Payments payments;

    BookingController(FlowContext flowContext, Bookings bookings, Payments payments) {
        this.flowContext = flowContext;
        this.bookings = bookings;
        this.payments = payments;
    }

    @PostMapping("/bookings")
    Booking book(@RequestBody NewBooking request) {
        Booking booking = bookings.create(request);
        flowContext.put("bookingId", booking.id());
        return booking;
    }

    @PostMapping("/payments")
    Payment pay(@RequestBody Card card) {
        long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
        return payments.pay(bookingId, card);
    }
}
```

- Values can be text, booleans, numbers, and lists and maps of these. The user cannot read or change them.
- All values together have about 2,500 bytes of room in the cookie, and 16 KB after a stage with server-side storage. `put` throws an exception when a value does not fit, so call it **before** a step that cannot be undone. An ID that only this step creates comes after it, and is small enough unless the room is nearly used up.
- The next request sees a value when this one succeeds: with a status below 400, or as the response check of the stage decides.
- Without a flow, `put` has no effect and `get` returns nothing. The same is true with `guardian.enabled=false`.
- When a flow is not enforced, `put` and `get` never throw an exception. The log has an error instead.
- When a request belongs to several flows and their values differ, `get` fails. `runs()` has the value of each flow.
- Only the thread that handles the request can use it.

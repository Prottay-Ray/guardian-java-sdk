# Answer blocked requests

A blocked request never reaches your code. The client receives a problem document (RFC 9457) with one of these codes:

| Code | Status | Meaning |
|---|---|---|
| `FLOW_VIOLATION` | 409 | Wrong order, timing or repetition, or a failed check |
| `FLOW_RUN_NOT_FOUND` | 409 | The user has not started the flow, their run has expired or ended, or it belongs to somebody else |
| `FLOW_RUN_OUTDATED` | 409 | The client sent an older state of its run. With server-side storage, Guardian knows that the run has moved on since then, mostly because this step is already done |
| `FLOW_RUN_BUSY` | 409 | Another request of the same run is being handled |
| `FLOW_BODY_TOO_LARGE` | 413 | The body is larger than `guardian.body.max-request-size`, and a check needs it |
| `FLOW_UNAVAILABLE` | 503 | Guardian cannot check the request at the moment |

Declare a bean to answer in another way. The status is already set:

```java
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GuardianAnswers {

    @Bean
    BlockedRequestHandler blockedRequestHandler() {
        return (request, response, reason) -> response.sendRedirect("/start-again?reason=" + reason);
    }
}
```

## When the last step comes twice

A customer confirms an order, and the response gets lost. So they send the step again, and Guardian blocks it, because it counts only once. **Do not tell them to start again before you have looked for their order.** Otherwise they order and pay twice:

```java
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GuardianAnswers {

    @Bean
    BlockedRequestHandler blockedRequestHandler(Orders orders) {
        return (request, response, reason) -> {
            Optional<Order> order = switch (reason) {
                case FLOW_RUN_OUTDATED, FLOW_RUN_NOT_FOUND ->
                    orders.find(request.getUserPrincipal(), request.getParameter("bookingId"));
                default -> Optional.empty();
            };
            response.sendRedirect(
                    order.map(found -> "/orders/" + found.id()).orElse("/start-again?reason=" + reason));
        };
    }
}
```

- `Orders` is yours. It must only find orders of this user, because the request was blocked and anybody can send any ID. The principal is null when nobody is signed in.
- `FlowContext` is empty here, so the client has to send what you search for, in the address or in a form.
- **Look for both codes.** `FLOW_RUN_OUTDATED` needs a run that was in the cookie before the step. When the stage before the last one already has server-side storage, the run is deleted at its end, and the answer is `FLOW_RUN_NOT_FOUND`, as for a run that has expired.

The reason in detail is only in the log and the [metrics](operation.md). They name flows and stages, and never contain values of a request.

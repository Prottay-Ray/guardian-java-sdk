# Applications of every kind

Most applications need nothing more than the [README](../README.md) says. This page lists what we tried in real applications with Spring Boot 3.5 and 4, and what yours has to do.

| Your application has | Does it work? | What you have to do |
|---|---|---|
| Spring Security with form login | Yes | Nothing. Requests that Spring Security refuses never come to Guardian. The logout leaves the run in the browser. With `guardian.run.owner=authenticated-user`, nobody else can use it, see [users.md](users.md) |
| Spring Security with JWT and no session | Yes | The client has to send the cookies of Guardian back, also when it signs in with a header. `guardian.run.owner=authenticated-user` uses the `sub` of the token |
| The actuator on another port, `management.server.port` | Yes | Nothing. Health and metrics are there, and requests to that port are never checked |
| A context path, `server.servlet.context-path` | Yes | Leave it out in the request matchers: with `/shop`, the path of `/shop/payments` is `/payments`. The cookie still counts for the whole host |
| A path for Spring MVC, `spring.mvc.servlet.path` | Yes | Write it into the request matchers: with `/api`, the path is `/api/payments`. A matcher without it never fits, and **the request is not checked** |
| [A proxy](#behind-a-proxy) in front of it | Yes | Matchers use the path that arrives at the application |
| [A page on another origin](#pages-on-another-origin) that calls it (CORS) | Yes, on the same site | Allow credentials, and send them |
| `spring-boot-devtools` | Yes | Nothing |
| Virtual threads, `spring.threads.virtual.enabled` | Yes | Nothing |
| Graceful shutdown | Yes | Nothing. Requests that are running end normally, and their stages count |
| Several application contexts in one process | Yes | Nothing. Each has its own flows, connections and threads, which end with it |
| [A native image](#native-image) of GraalVM | Yes, tried by hand | One option when you use Redis |
| Spring WebFlux instead of Spring MVC | **No** | It does not start and says why. Remove the starter, or set `guardian.enabled=false` |

## What to know about your application

- **A run ends at the latest 30 days after it started,** whatever its stages say. The same is true for the values in its context. What you need for longer belongs in the database of your application.
- **Endless responses.** Guardian holds a response back until it is complete or larger than the limit, because cookies come before the body. `text/event-stream` and `application/x-ndjson` are sent at once, and the stage then counts as done when they begin.
- **What expressions see** is what Spring gives to your handler. A request whose path has `..` is blocked when it could be a stage. If your application reads paths or JSON names without regard to case, or accepts several names for one field, the expressions have to consider this too.
- **Order of filters.** Guardian runs after Spring Security, at the order -50.
- **Repeated requests.** With client-side storage, a client can send an older state again and so repeat a stage. It cannot skip one. [Server-side storage](redis.md) prevents this.
- **Let every request matcher begin with the method and the path,** such as `request.method == 'POST' && request.path.startsWith('/bookings/')`. Guardian then rules out most of them [without running the expression](operation.md#what-it-costs).

## Which processes fit a flow

Ask these questions before you draw one:

| Question | If the answer is yes |
|---|---|
| Is there more than 24 hours between two requests? | The stage before needs [server-side storage](redis.md). With a cookie, all requests together have 24 hours at most, and no request renews them |
| Does the whole process take more than 30 days? | It does not fit into one flow. Leave the late requests out |
| Does another device, a colleague or another system send a later request? | It does not have the cookie. It has to [find the run by a value](redis.md#let-a-webhook-find-its-run), which needs server-side storage. Guardian then does not check who sends the request |
| Can one user go through it twice at the same time, for example in two tabs? | Only the run that began last goes on through the cookie. Starting again replaces the one before |
| Can the last request come again, such as a download or a printout? | The last stage ends the run, so it works only once. Let the flow end one request earlier, and let your code check the rest |
| Must a request count exactly once? | It needs [server-side storage](redis.md#choose-who-keeps-a-run). With a cookie, a client can send an older state again |

**Server-side storage on the first stage** lets everybody who can call it take room in your Redis. Only choose it when not everybody can, or when you limit how often one client can call it. [What it costs](https://github.com/Prottay-Ray/guardian/blob/main/docs/production.md) is in the guide for production.

If you are not sure, start in `MONITOR`. The flow then blocks nothing, and the log says which requests do not fit.

## A part of a path that changes

Write `{}` for it in the console, and `[^/]+` in an expression. **A narrower pattern leaves a way around the flow,** because Guardian leaves requests alone that fit no stage:

```text
request.path.matches('^/rentals/[0-9]+/deposit$')   // POST /rentals/+7/deposit is not checked
request.path.matches('^/rentals/[^/]+/deposit$')    // every ID is checked
```

Spring reads many texts as the number 7 for a `@PathVariable long id`, not only `7`. Each of these reaches the handler:

| Spelling | In the address |
|---|---|
| With a sign | `+7`, and `-7` as minus 7 |
| Hexadecimal | `0x7`, `0X7`, `-0x7`, `%237` (which is `#7`), `-%237`, and `+0x7` with Spring Boot 4 |
| With white space anywhere, which Spring removes | `%207`, `7%20`, `%097`, `7%0A`, `%E2%80%837`, and `1%202` as 12 |
| Digits of other scripts | `%D9%A7`, `%EF%BC%97` |

A UUID has other spellings too: in capital letters, `a-0-0-0-1` without the zeros, and with white space. For a `String`, every text reaches the handler.

With `[^/]+`, Guardian blocks all of them when the stage before is missing. A request check such as `request.segments[1] == string(context.rentalId)` compares texts, so it only lets the usual spelling pass.

## Behind a proxy

`server.forward-headers-strategy` can have any value. Guardian uses neither the host nor the scheme of a request, and its cookies are `Secure` whatever the proxy says. `X-Forwarded-Prefix` does not change what matchers see.

When the proxy changes the path, matchers need the new one. If it sends `/api/payments` on as `/payments`, the path is `/payments`.

## Pages on another origin

The page of `https://shop.example.com` calls `https://api.example.com`. The browser sends the cookies of Guardian only when both sides agree:

- The page sends them: `fetch(url, { credentials: 'include' })`.
- The application allows it: `setAllowCredentials(true)`, and the origin by its name, because `*` is not possible then.

**Set up CORS in Spring Security,** with `http.cors(...)`, or with a `CorsFilter` that has an order below -50. It then runs before Guardian, so the page can also read why a request was blocked. With only `@CrossOrigin` or `addCorsMappings`, the answer to a blocked request has no CORS headers, and the page sees nothing but a network error.

This works for hosts of the same site, such as two names below `example.com`. For a page on another site, browsers do not send the cookies, because they are `SameSite=Lax`. [Decision 29](decisions.md#29-coming-back-from-another-site) says why, and what to do after a payment page.

## Native image

An application with the starter, Spring Boot 4.2 and GraalVM 25 needs no hints for Guardian. Client-side and server-side storage, lookups, health and all messages at startup work as on the JVM. Our build does not test this, so test your own image before you rely on it.

- **With Redis, add `-H:+UnlockExperimentalVMOptions -H:+SharedArenaSupport`** on GraalVM 25. Netty, which Lettuce uses, needs it. Without it, the log has an `UnsupportedFeatureError` when a connection ends.
- As always with Spring, `guardian.enabled` and `guardian.run.owner` are fixed when you build the image. So you cannot [switch Guardian off](operation.md#switch-guardian-off) there with a restart. When somebody tries, a warning at the start says that Guardian is still on.

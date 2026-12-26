# Let a run belong to its user

Without more settings, a run belongs to everybody who has its cookie. So a stolen cookie of one user works for another. When your users sign in, let their runs belong to them. **With Spring Security,** one property is enough:

```properties
guardian.run.owner=authenticated-user
```

**For everything else,** declare a bean instead of setting the property:

```java
import io.github.prottayray.guardian.spring.RunOwnerProvider;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GuardianUsers {

    @Bean
    RunOwnerProvider runOwnerProvider() {
        return request -> Optional.ofNullable((String) request.getAttribute("userId"));
    }
}
```

- **A run takes the first user whose stage is done,** and never changes it. A flow can start before the user signs in. Until then, its run belongs to nobody, so start it after signing in when you can.
- **Everybody else gets the same answer as without a run:** `FLOW_RUN_NOT_FOUND`. This includes the user after signing out, until they sign in again. The log and the metrics have the reason `owner`, but never the name.
- **In `MONITOR`,** the request of somebody else passes, but `FlowContext` is empty for it.
- **All services of a flow need the same setting and the same names.** One service without it lets everybody use the runs, and its log warns about that. If a user is `anna` in the session of one service and `4711` in the token of another, their run is not found. Then use a `RunOwnerProvider` that returns the same ID everywhere. You need one too when two identity providers can give the same name to different people.
- **Webhooks have no user,** and a lookup without one is allowed. A lookup never gives a run to anybody. If your webhook signs in, for example with a password of the provider, it counts as another user. Then use a `RunOwnerProvider` that returns nothing for it.
- **A path that Spring Security ignores has no user,** for example with `web.ignoring()`. Do not use such paths as stages of a flow whose users sign in.
- **To turn it on,** first update all services to a version of the SDK that knows it, and then set it. Runs from before belong to nobody until their next stage, so no user is thrown out.

The application does not start when `authenticated-user` cannot work, for example because the filter of Spring Security comes after the one of Guardian. [Decision 23](decisions.md#23-who-a-run-belongs-to) has all rules.

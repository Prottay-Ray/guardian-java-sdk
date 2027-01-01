# Properties

Every property can also come from an environment variable, such as `GUARDIAN_CREDENTIAL_ID` for `guardian.credential-id`. The two secrets always should.

| Property | Default | Purpose |
|---|---|---|
| `guardian.server-url` | required | Base URL of guardian-server |
| `guardian.credential-id` | required | ID of the credential for this service and environment |
| `guardian.credential-secret` | required | Its secret. Keep it out of files in version control |
| `guardian.keys.<id>` | required | A key of 32 random bytes in Base64. The ID can have letters, digits, `_` and `-`, such as `k1` |
| `guardian.active-key-id` | the only key | The key for new cookies, while there is more than one. [Decision 21](decisions.md#21-shared-keys) says how to change keys |
| `guardian.service-name` | `spring.application.name` | Name of this service in the console |
| `guardian.audience-id` | none | Separates teams that share an environment. Production ignores it |
| `guardian.instance-id` | host name and a random suffix | Name of this instance in the logs of guardian-server |
| `guardian.enabled` | `true` | `false` [switches Guardian off](operation.md#switch-guardian-off). The other properties are then not read. `off`, `no` and `0` mean the same, and `true`, `on`, `yes` and `1` the opposite. With any other value, also an empty one, the application does not start |
| `guardian.monitored-flows` | none | IDs of flows that this application never enforces, such as `12,15`. [For an emergency](operation.md#a-flow-blocks-requests-that-it-should-not) |
| `guardian.run.owner` | none | `authenticated-user` lets a run belong to the user of Spring Security, see [users.md](users.md) |
| `guardian.cookie.domain` | none | Shares the cookies between the hosts of a domain, see [several-services.md](several-services.md) |
| `guardian.cookie.secure` | `true` | `false` allows cookies over plain HTTP. Use it only for development |
| `guardian.cookie.max-total-size` | `4KB` | How large all cookies of Guardian can be together |
| `guardian.cookie.max-request-headers-size` | `7KB` | How large the headers of a request can get through a cookie of Guardian. Keep it below the limit of the web server |
| `guardian.body.max-request-size` | `256KB` | The largest request body that an expression can read |
| `guardian.body.max-response-size` | `256KB` | How much of a response is held back until it is clear whether the stage is done |
| `guardian.redis.url` | none | Address of the Redis for runs, such as `rediss://user:password@redis.example.com:6379`. `rediss` uses TLS. It replaces the properties below up to `sentinel` |
| `guardian.redis.host`, `.port`, `.database` | none, `6379`, `0` | The address in parts |
| `guardian.redis.username`, `.password` | none | For `host` and `sentinel` |
| `guardian.redis.sentinel.master`, `.nodes` | none | Name of the master, and the Sentinels as `host:port` |
| `guardian.redis.sentinel.username`, `.password` | none | When the Sentinels need them |
| `guardian.redis.ssl.enabled` | `false`, `true` with a bundle | Uses TLS |
| `guardian.redis.ssl.bundle` | none | An [SSL bundle](https://docs.spring.io/spring-boot/reference/features/ssl.html) with your own certificates |
| `guardian.redis.connect-timeout` | `1s` | How long to wait for a connection. No request waits for it |
| `guardian.redis.timeout` | `200ms` | How long a request waits for one answer |
| `guardian.redis.max-context-size` | `16KB` | How large the values of a run can be in Redis |
| `guardian.configuration.file` | none | Where to save the last flows, so that the application can start while guardian-server is down or refuses the credential. They are also saved in the Redis of Guardian, if there is one, and the newest copy counts |
| `guardian.configuration.required` | `true` | `false` lets the application start without flows. Its requests are **not checked** until they can be loaded, so use it only for development |
| `guardian.configuration.refresh-interval` | `30s` | How often to ask for changes, from `1s` to `30s` |
| `guardian.configuration.request-timeout` | `5s` | How long to wait for a complete answer |
| `guardian.configuration.startup-timeout` | `30s` | How long to try again at startup when guardian-server cannot be reached. With saved flows, 10 seconds at most |

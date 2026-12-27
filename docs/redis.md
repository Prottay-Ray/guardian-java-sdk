# Server-side storage

With server-side storage, a store of your services keeps the run after a stage. Then this stage and the next one count exactly once in a run, and [a webhook can find the run](#let-a-webhook-find-its-run). The store is Redis. Flows with only client-side storage need none.

## Choose who keeps a run

Each stage chooses in the console where the run is after it:

| Storage | Where the run is | What is certain |
|---|---|---|
| **Client-side** | The client of the user keeps it, encrypted in a cookie. Your services store nothing | Nobody can skip a stage, or read, forge or change the run. But a client can send an older state again, so a stage can be repeated |
| **Server-side** | A store of your services keeps it, which all services of the flow share. The client only has a reference | Also: this stage and the next one count exactly once in a run. A last stage can use it too, and then only a marker is stored that the run has ended |

The store is a Redis of yours, not guardian-server. [This is how you set it up](#set-up-redis).

What your application gets:

| | Libraries that the starter brings | Added to an application with Spring Boot |
|---|---|---|
| Only client-side storage | `guardian-core`, Nimbus JOSE JWT, and `jackson-core` and SLF4J, which it usually has already | About 9 MB |
| Also server-side storage | The same, and Lettuce with Netty and Reactor, which you add yourself | About 7 to 8 MB more, unless it has them already |

Most of the first 9 MB is `guardian-core` with 7.9 MB. It contains the language of the expressions under package names of its own, so that it [never clashes with your libraries](decisions.md#2-libraries-in-the-core).

**Read the rest of this page before you use it in production.** It says how to set up this Redis so that it does not forget, which rights it needs, and how a webhook finds its run.

## Set up Redis

**All services of a flow need the same one.** Add the library for it and its address. Spring Boot knows the version:

```kotlin
implementation("io.lettuce:lettuce-core")
```

With Spring Boot 3.5, also raise [the versions of two libraries](../SECURITY.md#what-to-know-when-using-the-sdk) that Lettuce brings along.

```properties
guardian.redis.host=redis.example.com
guardian.redis.username=guardian
guardian.redis.ssl.enabled=true
```

The password belongs in the environment variable `GUARDIAN_REDIS_PASSWORD`. Guardian never uses the Redis of `spring.data.redis`.

**Set up this Redis so that it does not forget.** Otherwise a stage can count twice after a restart:

- `maxmemory-policy noeviction`. When it is full, new requests are blocked, but no run gets lost
- Persistence (`appendonly yes`) and a replica
- Redis 6.2 or later. Redis with Sentinel works, Redis Cluster does not

Guardian encrypts what it stores. Its user needs only these rights:

```text
ACL SETUSER guardian on >password resetkeys ~guardian:* -@all +evalsha +eval +get +set +del +hset +hget +hmget +hgetall +pttl +pexpire +pexpireat +zadd +zrem +zremrangebyscore +zrangebyscore +time +ping
```

Add `+select` for another database than 0. Lettuce also tells Redis its name and version. When this is not allowed, everything still works, and `+client|setinfo` avoids the entries in the `ACL LOG` of Redis 7.2 and later.

Use a Redis that is separate from the one of guardian-server and from the one of your application.

## What is in Redis

| Key | What it is for | When it expires |
|---|---|---|
| `guardian:{environment}:{audience}:run:{run ID}` | The run after a stage with server-side storage, encrypted | 5 seconds after the time that the stage gives the next one, and about 30 days after the start of the run at the latest. It is deleted at once when the run ends or moves to the cookie |
| `guardian:{environment}:{audience}:lock:{run ID}` | Only one request at a time has the run | After 30 seconds. It is renewed while your code runs, for one hour at most. After the stage, it stays for 5 seconds |
| `guardian:{environment}:{audience}:visit:{run ID}` | How often the run moved to Redis, so that an old cookie cannot bring it back. Only for flows that use both kinds of storage | When no cookie from before can be used any more, or with the run, whichever is later |
| `guardian:{environment}:{audience}:index:{hash}` | The IDs of the runs that a lookup finds by one value. The value itself is not readable | With the last run that has the value |
| `guardian:configuration:{service}/{audience}` | The last flows, one for each service and audience. They are signed, but not encrypted | **Never** |

`{environment}` is the ID of the environment. `{audience}` is empty when the application has none, as in `guardian:1::run:...`. While a request has a run, its keys do not expire.

**The saved configuration does not expire on purpose.** An application has to be able to start from it when guardian-server is down, also after a long outage. It is replaced after every change, so it does not pile up. When you remove a service for good, you can delete its key.

## What it promises, and what it does not

- A stage counts exactly once in a run when the stage itself, or every stage before it, has server-side storage. This is also true for a last stage: only a marker is stored, that the run has ended. When a stage leads to several stages and all of them have server-side storage, only one of them can be taken. Of two requests at the same time, one gets `FLOW_RUN_BUSY`.
- **A stage that is already done is blocked when it is sent again,** for example because the response got lost. The code is `FLOW_RUN_OUTDATED` when the run was in the cookie before the stage, and `FLOW_RUN_NOT_FOUND` when a run in Redis has ended. [Look for the result before the user starts again](blocked-requests.md#when-the-last-step-comes-twice).
- A new run can do the stage again. So can a request after a crash between your code and saving the run. When you call external systems, such as a payment provider, keep using idempotency keys.
- Values that the user must not go back to, such as a price, belong in a stage with server-side storage. The same is true for limits that must hold, for example how often a code can be tried.
- When only one of two branches may be taken, the stage before them needs server-side storage.
- After the last payment, stay with server-side storage. When the browser loses one response while a run moves back to the client, the run is lost.

[Decision 27](decisions.md#27-old-cookies) says what to watch out for with old cookies.

## Let a webhook find its run

A payment provider has no cookie of your user. A **lookup** finds the run by a value that both sides know, such as the ID of the payment. It needs two stages with server-side storage:

| Stage | Setting in the console | Example |
|---|---|---|
| *Pay*, a request of the browser | *Make the run findable by*, below *Keep the run*. It reads the `context` | `{"payment": [context.paymentId]}` |
| *Payment result*, the webhook | *Found by lookup*, and then *Look up by*, below *Find the run*. It reads the `request` | `{"payment": [request.body.paymentId]}` |

The handler of *Pay* puts the ID into the context, with `flowContext.put("paymentId", payment.id())`. After the webhook, the browser goes on with the cookie that it already has. The webhook never gets one.

**Anybody can send a request to the address of a webhook,** so:

- **Check the signature of the provider before Guardian,** in Spring Security or in a filter with an order below -50. A lookup only says which run is meant, not who is calling.
- **Index only values that your application created or got from the provider.** If you copy an ID from a request without checking it, somebody can bind the payment of another user to their own run.
- **Use a value that is new for every run and hard to guess,** such as the ID of a payment. When two runs have the same value, a lookup finds neither, and the log says so. A booking ID is not enough, because a user can start again with the same booking.

A caller that guesses gets the same answer whether the value exists or not: 409 with `FLOW_RUN_NOT_FOUND`. A webhook that is faster than the response of *Pay* gets it too. Payment providers send it again.

The number `5` does not match the text `"5"`. Convert it in the expression, for example with `string(context.paymentId)`. [Decision 30](decisions.md#30-lookups) has all rules.

**When a payment page sends the user back with a `POST`,** the browser leaves out the cookie. The same lookup helps there, with *Sent by the client, otherwise found by lookup* or *Found by lookup*.

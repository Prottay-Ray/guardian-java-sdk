# Several services in one flow

A cookie belongs to one host name. So the browser must reach **all services of a flow under the same host name**, for example `www.example.com/bookings` and `www.example.com/payments` behind one gateway. Different ports of a host count as the same.

If your services have names such as `bookings.example.com` and `payments.example.com`, set this in all of them:

```properties
guardian.cookie.domain=example.com
```

The cookies then go to every host below `example.com`. **This has a cost:** each of these hosts can also set such a cookie. If somebody controls one of them, they can give a user a run of their own, although they cannot read or change one. So use it only when you trust all hosts of the domain, and prefer one host name.

**Other clients,** such as mobile apps and scripts, have to keep the cookies and send them back, as a browser does.

**On your own computer,** Chrome and Firefox accept the cookies on `http://localhost`. Safari does not. Set `guardian.cookie.secure=false` there, only for development and in all services of the flow.

## One request in several flows

A request can be a stage of several flows, for example when hotels and tours have the same payment page. **Each flow checks it, and one without a run blocks it.** So a user who books a tour would never get past the hotel flow.

Turn on "Share requests with other flows" in the flow settings of **every** flow that has this request, and publish the new versions. Then a flow without a run gives way when another flow of the same project allows the request. That flow has to be in `ENFORCE`, and its run has to be from an earlier request. Without any run, the request is still blocked.

Flows in `MONITOR` never let a request pass for others, so both flows report `would_block` until they are enforced. [How to enforce flows that share a request](operation.md#flows-that-share-a-request) says what to do.

# When something goes wrong

| Situation | What happens |
|---|---|
| guardian-server cannot be reached at startup | The application tries again for about 10 seconds. Then it uses the flows that it saved last, and an error in the log says how old they are and what to do. They are in `guardian.configuration.file` and in the Redis of Guardian, and the newest ones count. The log names their environment. With neither, it tries until `startup-timeout`, and does not start. The error says what was missing, for example that the file does not exist yet |
| A new version adds a stage while users are in the middle of the flow | Their runs keep the old version, and its stages still work. The new stage is blocked for them with `FLOW_RUN_NOT_FOUND`, because their run cannot contain it |
| The first version of a flow starts while users are in the middle of it | Guardian does not know their earlier steps, so `ENFORCE` blocks them and `MONITOR` reports them. [Publish a first version in `MONITOR`](operation.md#change-the-mode-of-a-flow) |
| guardian-server refuses the credential at startup, or its answer cannot be used | The application uses the saved flows at once, with the same error in the log. Changes in the console do not reach it until this is solved. Without saved flows, it does not start |
| A new instance gets a request of a run with an older version | It loads older versions in the background, up to 10 seconds after the start. Until then, an enforced flow answers such a request with 503, and Guardian loads the version at once |
| A later refresh fails, for any reason | The last flows stay in use without a time limit. The log has one warning, and a message when it works again. When guardian-server is only too busy for the first refresh after the start, there is no warning |
| A version of a flow cannot be used, for example because it needs a newer SDK | Only this flow is affected. New runs go on with an older version, also after a restart, and the log has an error with the reason |
| **No version of a flow can be used** | **An enforced flow answers the requests for its stages with 503,** because it cannot check them. In `MONITOR` they pass and are reported. The log has an error with the reason. **Set an alert for `guardian_unusable_versions{effect!="waiting"} > 0`** ([more alerts](operation.md#when-a-version-cannot-be-used)) |
| Not even the request matchers of such a version can be read | **Its requests pass unchecked, also in `ENFORCE`,** because Guardian cannot know which requests they are, and must not take your application down. The error in the log says so, and the metric has the label `effect="unprotected"` |
| The setting of a flow cannot be read, because it needs a newer SDK | This flow goes on with its last setting, and all others get their changes. Without a last setting, nothing enforces it here. The log has an error, and the metric `guardian_unreadable_settings` is 1 |
| The cookies of a user would get so large that the web server refuses the next request | Guardian removes the cookies of other flows, or does not set the new one. The user has to start these flows again, and the log says why |
| A flow needs server-side storage, but the application has none | Enforced flows answer the stages that need it with 503. The log has an error that names them and the missing properties |
| Redis is down, slow or full | Only the stages that need it are affected: enforced flows answer them with 503. After 5 failures in a row, Guardian asks only every 5 seconds, so requests do not wait. Everything else keeps its speed. When Redis can be reached again, these stages work within about 5 seconds. [A host name that was unknown can take longer](decisions.md#28-failures-and-load) |
| Redis fails while your code runs | The user gets your response. The stage does not count, and the log has an error. The user can repeat it |
| A lookup finds more than one run, or the values that make a run findable cannot be read | The request is treated as if it had no run. The log says why |
| Redis restarts without its data | The users have to start their flows again |
| A `RunOwnerProvider` throws an exception or returns null | An enforced flow answers 503. All others let the request pass. The log names the provider and the type of the exception, but not its message, because that could contain the user |
| Guardian itself has a defect | A request that is known to belong to an enforced flow gets 503, and so does one that breaks the check of such a flow, for example because its cookies cannot be read. **All others pass, also unchecked ones** when Guardian fails before it asks the flows. After your code ran, the user gets your response. The log has an error, and [a metric counts what passed unchecked](operation.md#requests-that-passed-unchecked) |

**A flow blocks requests that it should not, and nobody can change it in the console?** Set `guardian.monitored-flows` to its ID and restart. [This says how](operation.md#a-flow-blocks-requests-that-it-should-not).

**Guardian itself has to go, at once?** Set `guardian.enabled=false` and restart. [This says what stops, and what other services do then](operation.md#switch-guardian-off).

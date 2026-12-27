# The flow file

A flow file contains one version of a flow as JSON. Tests use it instead of guardian-server, with [`@GuardianFlows`](../README.md#test-your-application). Keep it in the repository of your application, for example as `src/test/resources/flows/booking.json`. Then a pull request shows how the flow changes together with the code.

**Get it from guardian-console:** open a finalized version of the flow, and choose "Export as a file" in its menu, and then "Export". A script can use `GET /api/v1/flows/{flowId}/versions/{versionId}/file` of guardian-server instead. The same version always gives the same bytes, so save the file as it is, and do not format it again.

You can also write the file by hand. The names of the fields are those of the API of guardian-server.

## Example

```json
{
  "formatVersion": 1,
  "name": "Booking",
  "version": 3,
  "contextPropagationEnabled": true,
  "sharesRequests": false,
  "stages": [
    {
      "stageKey": "10000000-0000-4000-8000-000000000001",
      "name": "Create booking",
      "service": "booking-service",
      "type": "API",
      "storagePolicy": "CLIENT",
      "ttlMs": 1800000,
      "contextWhitelist": ["bookingId", "price"],
      "identifier": {
        "requestMatcher": "request.method == 'POST' && request.path == '/bookings'",
        "resolutionPolicy": "INITIALIZE"
      }
    },
    {
      "stageKey": "10000000-0000-4000-8000-000000000002",
      "name": "Pay",
      "service": "payment-service",
      "type": "API",
      "identifier": {
        "requestMatcher": "request.method == 'POST' && request.path == '/payments'",
        "resolutionPolicy": "COOKIE_ONLY"
      },
      "validator": {
        "delayMinMs": 0,
        "delayMaxMs": 600000,
        "repeatMin": 1,
        "repeatMax": 1,
        "requestValidator": "request.body.amount == context.price"
      }
    }
  ],
  "connectors": [
    {
      "fromStageKey": "10000000-0000-4000-8000-000000000001",
      "toStageKey": "10000000-0000-4000-8000-000000000002"
    }
  ]
}
```

## Fields

A field that is not listed here is an error, so a misspelled name cannot go unnoticed. Leaving a field out is the same as `null`.

| Field of the flow | Needed | Meaning |
|---|---|---|
| `formatVersion` | Yes | Always `1` |
| `name` | Yes | The name of the flow. Files that a test uses together need different names |
| `version` | No, `1` | The number of the version |
| `contextPropagationEnabled` | Yes | Whether values go from one request to the next |
| `sharesRequests` | No, `false` | Whether another flow can allow a request that has no run of this one. All flows that a test uses together are of one project. [Decision 10](decisions.md#10-one-request-several-flows) has the rules |
| `stages`, `connectors` | Yes | See below |

| Field of a stage | Needed | Meaning |
|---|---|---|
| `stageKey` | Yes | Names the stage in the connectors. In an exported file it is a UUID. By hand, any text works that no other stage has |
| `name` | Yes | The name of the stage. Tests use it, so no other stage of the flow can have it. guardian-server refuses such a version too, and does not distinguish between `Pay` and `pay` |
| `service` | Yes | The **name** of the service, as in `guardian.service-name`. At least one stage must belong to your application |
| `type` | No, `API` | Always `API` |
| `storagePolicy` | Except on last stages | `CLIENT` or `SERVER`. A last stage can only have `SERVER`, and then it counts exactly once |
| `ttlMs` | Except on last stages | How long the next stage can take. At most 24 hours with `CLIENT`, and 30 days with `SERVER` |
| `contextWhitelist` | No | The names of the values to keep. Without it, all are kept. `[]` keeps none |
| `identifier.requestMatcher` | Yes | Which requests are this stage |
| `identifier.resolutionPolicy` | Yes | `INITIALIZE` on the first stage. On all others `COOKIE_ONLY`, `IDENTIFIER_ONLY` or `COOKIE_OR_IDENTIFIER` |
| `identifier.lookupParams` | With the last two | By which values of the request to find the run |
| `identifier.indexParams` | No | By which values of the context the run can be found. Needs `SERVER` |
| `validator.delayMinMs`, `.delayMaxMs` | No | How long after the stage before. Without `delayMaxMs`, there is no maximum. When the stage before has `CLIENT`, [5 seconds are tolerated](decisions.md#24-stage-ttl) |
| `validator.repeatMin`, `.repeatMax` | No | How often the stage happens. In a `validator` without `repeatMax`, this is once, or any number of times when the stage has a connector to itself |
| `validator.requestValidator`, `.responseValidator` | No | The checks |

A connector has `fromStageKey` and `toStageKey`.

## What is checked

The test does not start when a file is not valid, and the message says why. These rules hold, as in guardian-server:

- There is exactly one first stage and at least one last stage, and every other stage is on a way between them.
- A stage that can happen more than once has a connector to itself, and only such a stage.
- The fields above fit together, and all expressions compile.

guardian-server checks more when somebody publishes a flow, for example whether an expression reads a field that no request has. So a file that works in a test can still be refused there.

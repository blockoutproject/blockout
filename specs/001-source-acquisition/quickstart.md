# Quickstart: validate source acquisition

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic supplier responses and a controlled clock. The [specification](spec.md) owns the expected behavior.

## Boundary evidence

Run `npx nx run collector:test` from the repository root. Use the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary) for the collector, generated HTTP client, backend and PostgreSQL boundary.

### Backend admission

With Docker running, check F01 on disposable PostgreSQL from the repository root.

```sh
npm run bundle:contracts
./mvnw -B -ntp -pl apps/backend verify \
  '-Dtest=com.blockout.backend.collection.**.*Test,!**/*IntegrationTest' \
  '-Dit.test=com.blockout.backend.collection.**.*IntegrationTest'
```

In `CollectionAdmissionIntegrationTest`, check the shared FFVB publication before and after a URL change, incomplete role evidence and a reserved sibling. For LNV, check that a free match can supply points during another phase's passage, that a reserved table blocks that read and that a grant cannot cross pools or matches. Compare statement counts within a page and check the detail cursor across pages. In the result tests, verify rejection of misplaced sporting timestamps, retention of the latest ordinal and independent completion of overlapping cycles.

## Discovery and professional adapter checks

Use fixtures with a valid seasonal root, an unrelated round and contradictory context. A qualified root can supply a catalog while the invalid contexts are refused.

### Passage order and publisher selection

Check admission before provider reads and preserve observation order across repeated reads of a shared resource. Verify that each applicable scope gets its own outcome.

Use `FfvbPublicationLatencyIntegrationTest` and `CollectorSportingBoundaryIntegrationTest` in the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary). Count one FFVB page and export for a changed result with a qualified table outside its ordinary schedule. Check the public result, points and standings. For LNV, verify that match-specific attempts precede the final standings refresh and optional documents.

Older collectors can reject FFVB conditional standings or division publications without a round. Release the backend and collector together. Stop the old collector before the new backend admits work, following the [coordinated rollout procedure](../../MAINTAINING.md#verify-the-rollout). The [deployment workflow](../../.github/workflows/deploy.yml) updates the backend first and does not stop the old collector beforehand.

### Fast FFVB check during routine collection

Use a controlled publication change to check that eligible fast work advances alongside routine collection.

### Recently final matches with missing points

Verify that a known final match can fill missing set points while retaining its identity and accepted result.

### Whole-control success during overlapping passages

Complete distinct and overlapping scopes. Verify that partial work cannot be presented as complete coverage.

### Shared publication decoding

Verify reuse in a single passage and a fresh read on a later passage. Cover a failed shared read with retained facts.

Run the division scenarios in `CollectionAdmissionIntegrationTest` and `FfvbObservationReaderIntegrationTest` with synthetic data. Compare four due pools against one due pool, different seasons, organizers and tours, and an overlapping passage. Count one page and one export for the four pools. Check membership across two admission pages, the original catalogue links, each table and each match document. Remove a pool marker, redirect a division to an empty individual calendar, repeat a reference in an unsupported section and truncate an export. Verify that unaffected pools remain readable where possible and that a later correction updates the original match. Before expanding coverage, verify each individual calendar against the full division page, export, standings and document context for that season. Keep operational evidence private.

### Source preparation and seasons

Exercise valid qualification, a refused source and a closed season. Verify that closing admission retains accepted sporting reads.

### Professional sources

Use synthetic professional calendar, standings and detail responses. Check that absent or ambiguous documents leave other useful facts available.

## Club and geocoding

Use controlled club and geocoding responses. Check that a stale result cannot replace a newer accepted locality.

## Core scenarios

Cover accepted, stale, refused and partial observations with synthetic calendars and results. Check retained sporting facts through their owning reads.

## Collector partial success and absence

Compare a complete observation with a partial one. Only the complete observation can establish absence within its qualified scope.

### FFVB match documents and published results

Test document eligibility separately from score publication. Keep the accepted score available when the document is missing or unavailable.

## Contract and native validation

Use the [canonical contracts](contracts/README.md) and [repository verification targets](../../README.md#verification). Use a local native client for changed mobile journeys and the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).

### Suivi and Bilan

Compare current controls and recorded scope outcomes with synthetic partial and complete runs. Distinguish an unavailable status from a successful empty result.

### Sources and season activation

Verify refusals for unsuitable sources and confirm that approved source actions respect season state and operator permissions.

## Ordered uncertainty cases

Interrupt an acknowledgement and verify that the collector preserves accepted facts while subsequent work follows backend eligibility.

## Paired collector and backend rehearsal

Run compatible local revisions against a disposable migrated database through the [collector integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary). Verify that the retained match identity, result and set points survive a version switch.

## Provider concurrency and season closure

Exercise independent and overlapping work, then close one season. Verify that eligible work and retained results follow the [collection requirements](spec.md#requirements).

## Explicit cycle interruption

Interrupt a synthetic run and verify that completed facts survive while further work follows the current run's eligibility.

## Operational diagnostics

Review synthetic diagnostic states through the app or test suite. Keep hosted records in private operating documentation.

### Sports provider routes

Capture requests on loopback with the [collector settings](../../apps/collector/.env.example). Expect one `User-Agent` per request. Check `blockout` on FFVB discovery, pages and export POSTs, and the native client value on LNV pages and document POSTs. Override the identities independently and verify that IGN and backend requests remain unchanged. Reject empty FFVB identification, control characters and outer spaces at startup.

Use the collector suite with synthetic origins and a loopback proxy. Check direct defaults, then give FFVB and LNV the same endpoint. Verify each client reports its own failure if the shared proxy refuses both tunnels. Change only one endpoint and check that each proxy receives the intended requests. Geocoding stays direct. Verify GET and form POST, forbidden redirects and an unreachable proxy. Confirm that a configured route cannot silently fall back to a direct read.

Compare an origin refusal with a tunnel refusal and a connection failure. Only the origin refusal supplies an origin HTTP status. Have the proxy refuse CONNECT with a 403 or 407 and leave its response body open. Confirm that the client reports the refusal status and releases the connection without waiting for the body. Keep all diagnostics independent of the endpoint names.

### FFVB request budget and rollback

Use one collector with loopback origins only. Leave the shared permit count, LNV and IGN settings alone. The following [FFVB overrides](../../apps/collector/.env.example) reproduce the trial. Neither rate is a provider guarantee.

```sh
BLOCKOUT_ACQUISITION_FFVB_STARTS_PER_MINUTE=18
BLOCKOUT_ACQUISITION_FFVB_ORDINARY_REFRESH_PERIOD=3350ms
BLOCKOUT_ACQUISITION_FFVB_REFRESH_PERIOD=3350ms
BLOCKOUT_ACQUISITION_FFVB_PERMIT_TIMEOUT=45s
```

With a full reserve, three independent readers can start together. Then a start returns every 3.35 seconds. At most 18 physical requests may start in any rolling minute. The 19th must still wait when saved starts would exceed this cap. Compare with 15 per minute using four-second intervals. With three ordinary reads waiting behind active scores, allow for twelve turns and any additional rolling-window wait. A finite permit timeout may still refuse a request. Count these refusals separately from origin responses.

Run `./mvnw -o -B -ntp -pl apps/collector verify` with the local prerequisites. Check `FfvbRequestBudgetTest` and `ProviderHttpClientIntegrationTest`. Replay identical calendar GETs and export POSTs alongside discovery and club reads, once with ordinary calendars and once with fast calendars. Compare time to the first export and the last ordinary read at equal coverage. Count each redirect and retry in `collection.provider.exchange`. Compare logical reads in `collection.provider.fetch.duration` and measure [integration and public freshness](#compare-coverage-requests-and-freshness) separately.

Return a 429 with a short `Retry-After` on one export. Expect no new FFVB start before expiry, paced recovery at no more than 15 per rolling minute until restart, with no catch-up burst, and independent LNV progress. Repeat without a usable delay. Expect a one-minute shared pause and a local refusal without another exchange if the remaining pause exceeds the permit wait.

The pause lives in the collector process. Let it expire before restarting. Restore the four previous FFVB settings, removing overrides previously absent, and restart the collector. To roll back the code, restore the previous collector image. No schema or schedule change is needed.

### Provider schedules and rollback

Apply the [pool migration](../002-sporting-data/data-model.md) before upgrading the backend. The backend owns [schedule defaults](../../apps/backend/src/main/resources/application.yaml) and [environment overrides](../../apps/backend/.env.example). Restart it after changing settings. Use an IANA zone per provider and distinct local quiet times, start inclusive and end exclusive. A 22:30 to 03:30 range crosses midnight. The zone also selects the date for untimed FFVB matches. It does not reinterpret reliable source instants.

Polling stays on a five-minute UTC grid. Use positive durations with explicit units. Each interval below must be a multiple of the preceding one, starting with five minutes. The last must divide the collector's two-hour rotation. Equal values are valid.

- FFVB uses `fast`, `active`, `stable`, `quiet`.
- LNV uses `fast`, `day`, `quiet` for a phase and `fast`, `details` for individual matches.

To restore the previous intervals, start with the supplied defaults and set these three backend variables. Keep the nullable column on application rollback. Removing the overrides restores adaptive schedules.

```sh
BLOCKOUT_COLLECTION_SCHEDULES_FFVB_STABLE=30m
BLOCKOUT_COLLECTION_SCHEDULES_FFVB_QUIET=30m
BLOCKOUT_COLLECTION_SCHEDULES_LNV_QUIET=30m
```

### Compare coverage, requests and freshness

Run `CompetitionSchedulePropertiesTest` and `CollectionCadenceTest` with the backend suite. Compare the same 288 ticks on a 24-hour Paris day with and without the overrides. Count opportunities per already attempted role. Stable FFVB goes from 48 to 22 and ordinary LNV from 48 to 44. Active FFVB and discovery stay at 48. A grid-aligned reliable start gives 61 fast ticks including both boundaries. Verify the spring gap, repeated autumn hour, a second provider zone, incomplete outcomes, an explicit request and repeated worker saturation separately.

Replay each due publication against the same loopback fixtures, limits and publication times. Count actual GETs and POSTs at the peer, including retries, redirects and shared responses. Separate catalogue traffic. Compare expected eligible groups, completed acquisition and integration, rejected or missing rows and skipped opportunities before interpreting fewer requests. Use the [paired rehearsal](#paired-collector-and-backend-rehearsal) for end-to-end checks with `FfvbPublicationLatencyIntegrationTest` and `FfvbUrgentOverlapIntegrationTest`. Measure from known publication to first observation, acceptance and first public score and compatible points separately. Include a late correction just after a quiet read. A stable pool can wait close to two hours for that correction.

Check the [observed control counts and calendar reads](../003-shared-quality/contracts/README.md#sporting-diagnostics) separately. Use the deployed backend settings to verify intervals and time zones. Compare collector `collection_schedule` skips and saturation with backend `collection.admission.duration` and collector `collection.provider.exchange` counts. Match the provider and window before interpreting totals. Exchanges include retries and redirects.

Before promotion, maintainers should compare equivalent preproduction periods by provider, local time, match activity and eligible population, with unchanged routes and budgets. Record coverage, actual requests and bytes, admission statement counts and latency, database and process CPU and memory, permit waits, failures, saturation, skipped work and score and points delays. Compare late corrections against independently timed publications where available. Mark unknown publication times as unknown. Investigate lost coverage or slower corrections before promotion and restore the previous intervals if the trade-off is unacceptable. Keep operational evidence private.

### Admission timing

Check controlled first and subsequent opportunities, including a refused admission. Compare [target selection and transaction completion](plan.md#admission-timing) on disposable PostgreSQL with the same numbers of organizers, pools, matches and due targets.

### Publication read qualification

Use loopback responses to verify complete, partial and failed publication outcomes.

### Scheduling fairness and load

Use a bounded fixture to verify independent eligible scopes can progress.

## Bounded initial reconstruction

Check initial acquisition with synthetic historical fixtures and verify announcement behavior through the [transition specification](../014-v1-v2-transition/spec.md).

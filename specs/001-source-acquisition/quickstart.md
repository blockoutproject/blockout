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

The previous collector rejects pages with FFVB conditional standings. Release the backend and collector together. Stop the old collector before the new backend admits work, following the [coordinated rollout procedure](../../MAINTAINING.md#verify-the-rollout). The [deployment workflow](../../.github/workflows/deploy.yml) updates the backend first and does not stop the old collector beforehand.

### Fast FFVB check during routine collection

Use a controlled publication change to check that eligible fast work advances alongside routine collection.

### Recently final matches with missing points

Verify that a known final match can fill missing set points while retaining its identity and accepted result.

### Whole-control success during overlapping passages

Complete distinct and overlapping scopes. Verify that partial work cannot be presented as complete coverage.

### Shared publication decoding

Verify reuse in a single passage and a fresh read on a later passage. Cover a failed shared read with retained facts.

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

### FFVB weekly programme comparison

Run `node --test apps/collector/qualification/ffvb-weekly.test.mjs` with synthetic observations. For a private comparison, run `node apps/collector/qualification/ffvb-weekly.mjs < "$PRIVATE_SAMPLE"`. The tool reads JSON from standard input without making requests, publishing results or triggering notifications.

1. Before an authorised observation, fix a time window, cadence, one request budget for the entire sample and a group of known matches from the same full calendar. Use the existing shared FFVB allowance. The sample budget measures observation cost and grants no additional capacity.
2. Read the weekly programme and full calendar in consecutive pairs. Alternate which goes first. Count every physical request once, including preparation, redirects, failures and retries. Charge a shared read once across all matches. Stop at the window or budget limit or on provider refusal. Skip missed rounds without catching up.
3. Match locally using verified identities and orientation. Keep one slot per known match in the same order across both sources and all rounds. Exclude new rows. Keep identities, payloads and private observations outside Git.

This synthetic sample shows two rounds for one match.

```json
{
  "budget": 6,
  "rounds": [
    {
      "week": "2026-W51",
      "weekly": { "at": 0, "requests": 1, "scores": ["pending"] },
      "calendar": { "at": 2, "requests": 2, "scores": ["pending"] }
    },
    {
      "week": "2026-W51",
      "weekly": { "at": 63, "requests": 1, "scores": ["3/1"] },
      "calendar": { "at": 60, "requests": 2, "scores": ["3/1"] }
    }
  ]
}
```

Use elapsed seconds on one monotonic clock for `at` when each result read completes. Keep distinct times in chronological, non-overlapping pairs. Use the programme week for `week`. A week change resets timing while calendar changes across weeks remain unpaired. Record the exact normalised result without leading zeros (e.g. `3/1` or `F/P`), `pending` for a present match without a result, `absent` for a missing match on a successful read or `unknown` for a failed or ambiguous observation. Only the final pair may omit its second read. Record the stop time, zero requests and all `unknown` for that read. It contributes no pair gap.

Compare both read orders separately. Each has `matches × rounds` expected observations. Check `bothPresent` and `sameResult` against expected observations and `calendarResults` respectively. A weekly result while the calendar is pending counts as `calendarPending`. This may also follow a withdrawal. Only paired transitions establish a lead. Inspect disagreements, absences and unknowns alongside the largest pair gap and total cost. Exit code 1 indicates invalid input. Exit code 2 preserves the report for repeated read order or budget overrun.

The calendar anchors appearances (pending to result), corrections (changed result) and withdrawals (result to pending). Time a change only between two agreements with exactly one transition per source. Missing reads widen the interval. Each transition falls between the last different and first changed observation. Subtract the calendar interval from the weekly interval. Negative lag means earlier, positive means later and overlap leaves the order uncertain. Bounds span all paired changes of each kind. Review unpaired changes too, including those unresolved at the end of the window.

Share only aggregates. Existing results alone give no timing evidence. Review both read orders and qualify live score changes before considering detection. The bounds describe observed changes. They cannot establish publication times or rule out changes between reads.

#### Project the cost of detecting changes

The report sums actual requests across the sampled pairs, even when no score changes. Separately replay a peak window at national, regional and departmental levels. For each proposed three-minute interval, estimate starts as `active organisers + 2 × distinct publications to confirm + extra requests`.

- Count one weekly page per active organiser. Charge additional pages, redirects and retries separately.
- Count one HTML page and one CSV per verified division or individual publication requiring confirmation. Group changes already known for the same publication, including corrections, into one confirmation. Count a later recheck separately. Include individual reads for ungroupable pools and direct checks for missing or late signals. Count each periodic reconciliation once.
- With 20% reserved for other work, 18 starts per minute leave at most 43 starts in three minutes, and 15 leave 36. For example, 12 organisers, 11 grouped publications, two individual publications and one retry require 39 starts. This fits only the first estimate. Check actual ordinary demand, rolling limits, pauses and completion times. Parallel downloads share the same allowance.

These are qualification scenarios. Keep existing schedules and official calendar confirmation. Before enabling detection, measure missing and late changes at peak. Separately time first observed official visibility, ingestion, public availability and [eligible push submission](../011-notifications-delivery/spec.md). The proposed target is 95% of eligible first results submitted to Expo within five minutes of first observed visibility. A paired sample alone cannot measure this. Track Expo acceptance separately from device delivery. Corrections must never trigger another push.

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

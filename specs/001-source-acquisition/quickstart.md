# Quickstart: validate source acquisition

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic supplier responses and a controlled clock. The [specification](spec.md) owns the expected behavior.

## Boundary evidence

Run `npx nx run collector:test` from the repository root. Use the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary) for the collector, generated HTTP client, backend and PostgreSQL boundary.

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

### Admission timing

Check controlled first and subsequent opportunities, including a refused admission. Compare [target selection and transaction completion](plan.md#admission-timing) on disposable PostgreSQL with the same numbers of organizers, pools, matches and due targets.

### Publication read qualification

Use loopback responses to verify complete, partial and failed publication outcomes.

### Scheduling fairness and load

Use a bounded fixture to verify independent eligible scopes can progress.

## Bounded initial reconstruction

Check initial acquisition with synthetic historical fixtures and verify announcement behavior through the [transition specification](../014-v1-v2-transition/spec.md).

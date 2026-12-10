# Quickstart: validate source acquisition

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic supplier responses and a controlled clock. The [specification](spec.md) owns the expected behavior.

## Boundary evidence

Run `npx nx run collector:test` from the repository root. Use the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary) for the collector, generated HTTP client, backend and PostgreSQL boundary.

## Discovery and professional adapter checks

Use fixtures with a valid seasonal root, an unrelated round and contradictory context. A qualified root can supply a catalog while the invalid contexts are refused.

### Passage order and publisher selection

Check admission before provider reads and preserve observation order across repeated reads of a shared resource. Verify that each applicable scope gets its own outcome.

### Fast FFVB check during routine collection

Use a controlled publication change to check that eligible fast work advances alongside routine collection.

### FFVB request budget

With a controlled HTTP peer, run the collector with its defaults, explicit shared settings and FFVB-only overrides. Use the same synthetic work in each run. Count requests and check rate and time spent waiting for permits with and without a fast FFVB passage. Exhaust a permit in each FFVB limiter and check that a zero wait refuses immediately. Check that invalid intervals or waits fail configuration binding and that LNV and IGN retain their shared settings. Run `npx nx run collector:test`.

For authorized hosted qualification after merge, use the [preproduction workflow](../../MAINTAINING.md#validate-a-candidate-in-preproduction). Compare the reference profile and the candidate on the same collector build with comparable season, organizer and target selections, window lengths and fast-passage activity. Vary one setting per comparison. With one permit per period, an ordinary interval of `1250ms` caps ordinary FFVB exchanges at 0.8 per second. A trial with a lower ceiling during fast activity uses the existing FFVB peak setting in a separate comparison. Compare physical exchanges per second and their HTTP statuses, successful reads and scoped failures, cycle duration, and the age of the last useful result for the same scopes. Read current Bilan results separately from event counts. Record the aggregate comparison and its limits, keeping raw diagnostics in private operations records. To revert the profile, restore the previous settings and confirm the same collector build has resumed collection.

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

### Admission timing

Check controlled first and subsequent opportunities, including a refused admission.

### Publication read qualification

Use loopback responses to verify complete, partial and failed publication outcomes.

### Scheduling fairness and load

Use a bounded fixture to verify independent eligible scopes can progress.

## Bounded initial reconstruction

Check initial acquisition with synthetic historical fixtures and verify announcement behavior through the [transition specification](../014-v1-v2-transition/spec.md).

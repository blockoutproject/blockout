# Quickstart: validate sporting consultation

## Prerequisites and setup

Follow the [local development setup](../../README.md#local-development) and [verification commands](../../README.md#verification). Use synthetic sporting data and a compatible native client for changed mobile interactions.

## Scenarios and expected outcomes

- Open Club, Team, Pool and Match with a public session. Hidden resources remain unavailable and missing optional information leaves independent sections usable.
- Change a season or tab, then return. The selected resource, ordinary navigation and scene positions follow the [specification](spec.md).
- Read a calendar and standings from the same fixture. Calendar order and published numbers and statistics remain consistent with the accepted facts.

### Native map cases

Test no location, partial locations and colocated teams on a compatible local client. Verify selectable teams, reachable controls and available attribution.

## Validation scope

Use the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). Record what the local runtime exercised. Provider-backed checks use their own approved environments.

### Native time presentation

Compare date-only and timed matches across time zones and a daylight-saving boundary. Unknown times stay unknown.

### Complete-day calendar qualification

Use gaps and more than one page of dates. Verify complete days, stable order and no duplicated matches. Retry a failed continuation from the retained list.

### Official standings and participant reads

Compare a published row, an unmatched row and a known team without an official row. Keep published statistics and separate participant reads.

### Participation titles

Verify the labels for an available or missing division and season through the participant view.

### Participant map checks

Check that selecting a marker links to the intended team and preserves the current scene on return.

### Compact sporting headers

Scroll a sporting detail with normal and enlarged text. Keep relevant identity, tabs and actions readable across collapse and return.

### Match recap and missing facts

Cover upcoming, provisional, final, special and unavailable results. Verify that the compact header and recap agree without inventing a score or time.

### Sporting recovery and match rereads

Fail an initial read and a continuation separately. Confirm that Retry affects the failed read and preserves current authorization and navigation context.

### Match document cases

Use synthetic eligible, missing, invalid and interrupted PDF responses. Verify safe refusal or retry, native opening and return to the same Match.

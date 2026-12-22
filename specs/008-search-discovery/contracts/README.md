# Contracts: search and discovery

The authoritative surface is [mobile/openapi.yaml](../../../contracts/http/mobile/openapi.yaml), extended by [discovery paths](../../../contracts/http/mobile/discovery/paths.yaml), [parameters](../../../contracts/http/mobile/discovery/parameters.yaml) and [schemas](../../../contracts/http/mobile/discovery/schemas.yaml). This folder contains no editable API copy.

## Provider, consumers and ownership

The existing backend provides all four reads; the mobile consumes them. F04 owns text matching, examples, filters and traversal. F02 owns identity, classification, source/manual values, aliases and visibility. Existing [consultation representations](../../../contracts/http/mobile/consultation/schemas.yaml) supply identical team/pool summaries; F03 owns detail destinations. F12 owns optional maintenance admission; F13 owns error and generation conventions.

| Operation                      | Representation and behavior                                                       |
| ------------------------------ | --------------------------------------------------------------------------------- |
| `GET /clubs`                   | Club summaries, searchable by name and current city; no sporting filters.         |
| `GET /teams`                   | Existing team summaries, with the selected season/division/format/gender filters. |
| `GET /pools`                   | Existing pool summaries with the same filter concepts.                            |
| `GET /sporting-search-options` | Current choices for the required team/pool type; no option catalogue for clubs.   |

Collection reads use empty text for up to five current deterministic examples and nonempty text for pages of up to twenty matches. Each empty-text read evaluates current eligible candidates under the active filters; a successful later read may replace the previous examples. `cursor` is forbidden with empty text and is a native position for nonempty-text traversal; clients reuse it with the same criteria, while cross-context reuse can skip results and grants no access. Unknown or ineligible filter identities produce no matches, without silently broadening criteria. Invalid parameter shapes/combinations return the shared bad-request response. No custom bulk dispatcher or route per screen is added.

Successful JSON uses `Cache-Control: no-store`. Existing BadRequest, Unauthorized, Forbidden and AccessUnavailable responses cover validation, explicit bypass refusal, maintenance and ordinary dependency failure. There is no search-specific error vocabulary or empty-on-failure fallback. Native timeouts and engine exceptions are failures, even if some hits were available; the native request disallows partial shard results.

## Compatibility and generation

These are additive routes; existing F03 routes and wire meanings remain unchanged. Collections have meaningful `clubs`, `teams` or `pools` fields with optional `nextCursor`; no total or snapshot promise. Reuse F02 format/gender enums, F03 identity/season/classification/summary components and existing shared error/header components. Generated MVC conversion/Bean Validation own query types and bounds; unknown query fields are ignored. Only actual mode exclusions and cursor parsing remain handwritten; additive response properties remain accepted. No inheritance composition or duplicate enum is needed.

Use the [shared generation pipeline](../../003-shared-quality/contracts/README.md#source-composition-and-generated-outputs). One validated JSON response enters Query once. The collector consumes no F04 HTTP endpoint; after-commit projection requests and current sporting reads are in-process application interfaces, with no extra REST surface. UUID-based detail routes remain the mobile's existing navigation contract; these additions do not claim a hypermedia API.

Use the [validation guide](../quickstart.md#contracts-and-access) for generated compilation, query parameters, Unicode length and response validation. Discovery's generator tag isolates its four operations; story adapters supply business responses and shared access admission. Generated files remain ignored outputs.

## Existing support navigation boundary

Only a confirmed [F10 screen report](../../012-reports-feature-suggestions/contracts/README.md#mobile-entry-and-origin) identifies Search. Return to the mounted visit with input and any pending choices intact while authorized. Search supplies only its screen name. Automatic context excludes the selected tab, query, pending and applied filters, raw errors and images. F10 still permits user-selected attachments.

## Mobile Search controls

- `/search` exposes one controlled text value and the settled resource tab. Its clear action clears text only. Teams and Pools supply Filters with the applied-state indication and open action under [FR-011 and FR-024](../spec.md#functional-requirements). Clubs supply neither. Empty-state reset retains its separate criteria action.
- `/search/filters` edits the [originating tab’s draft](../data-model.md). Reset changes the draft, Apply commits it and dismissal discards it. No query text or editable selection travels in the route.
- `/search/choice` accepts a single `field` of `seasonId`, `divisionId`, `format` or `gender`. Selecting one offered value or the unrestricted option updates only that field and returns to Filters. Back and native dismissal return without writing. An invalid field shows a dismissible error without Retry. A failed options read keeps the draft behind retryable feedback.
- Use the existing typed options, including division identity, name, `color` and optional `logoUrl`. The presentation change adds no wire field, permission or persistent state.

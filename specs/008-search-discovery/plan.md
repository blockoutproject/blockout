# Implementation Plan: Search and discovery

**Feature**: `008-search-discovery` | **Date**: 2026-12-22 | **Spec**: [spec.md](spec.md)

**Input**: [spec.md](spec.md) and the accepted [F03 consultation](../007-sporting-consultation/plan.md) and [F02 sporting data](../002-sporting-data/plan.md) plans.

## Summary

Provide public club, team and pool discovery through the existing backend and mobile application. PostgreSQL remains sporting truth; OpenSearch supplies tolerant candidates with strict filters and complete pagination on unchanged data. Current sporting rules govern every returned representation. After-commit updates and a regular full rebuild maintain the derived indexes without a broker, durable work queue or recovery platform.

The fixed header, Filters and the four choices retain their [shared controls](../003-shared-quality/plan.md#native-paging-and-scroll-composition). Search uses [F03 sporting rows](../007-sporting-consultation/plan.md#sporting-list-rows) for both examples and text results. Matching, example limits, pagination, advertising and navigation stay unchanged.

## Technical Context

**Language/Version**: Java 25 Temurin/Spring Boot 4.1.1 and TypeScript/Expo SDK 58, React Native 0.88, React 19.3.0 under [F13](../003-shared-quality/plan.md#technical-context).

**Primary Dependencies**: OpenSearch 3.9.0, official `opensearch-java` 3.10.0 with Apache HttpClient 5 transport; existing Spring transaction events and scheduling, JPA/Hibernate, TanStack Query and F13 OpenAPI generation. No Spring Data OpenSearch layer. Java 25/client integration is a qualification gate; the published client matrix does not list Java 25.

**Storage**: PostgreSQL 18.6 owns sporting facts, verified identity aliases and division terms. Three derived OpenSearch indexes per environment; mobile visit state stays in memory. No search history, persistent mobile search cache or server cursor store.

**Testing**: JUnit/Spring MVC, Testcontainers with PostgreSQL and the selected OpenSearch image, generated Java/TypeScript integration, Jest Expo/React Native Testing Library, repository documentation/contract checks and native accessibility checks within [F13 FR-030](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). [Quickstart](quickstart.md) defines runnable validation scenarios and expected outcomes.

**Target Platform**: Host-run backend and native iOS/Android app for local development, with isolated OpenSearch/Testcontainers qualification; [F13](../003-shared-quality/plan.md#hosted-packaging-and-delivery) owns private hosted environments.

**Project Type**: Search capability in the modular backend, a derived search engine and the existing mobile feature; no additional business service.

**Performance Goals**: None beyond correct bounded operations and the accepted propagation behavior. No latency, load, capacity or monthly availability programme.

**Constraints**: Public free access; current restrictions override indexed or retained data; all meaningful query terms count; no silent result cap or failure-as-empty; no provider/engine call inside a business SQL transaction; ordinary mobile read recovery follows [F13](../003-shared-quality/plan.md#frontend-server-read-conventions).

**Scale/Scope**: Clubs, seasonal teams and pools only. Five empty-text examples, up to twenty textual results per page, no total limit. Input remains at most 200 Unicode characters, without a visible counter or another token-count limit.

## Constitution Check

| Principle           | Before research / after design                                                                                                                                                                                                                                              |
| ------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| I — Specification   | F04 owns current deterministic examples, ordinary cache reuse and successful-read replacement alongside format/gender search, scoped division abbreviations and matching limits.                                                                                            |
| II — Ownership      | F02 owns identities, effective data, aliases, classification and visibility; F04 owns candidate matching and browsing; F03 owns destinations. F13 retains the shared local/hosted runtime and diagnostic boundaries.                                                        |
| III — Design        | The maintainer approved the Search direction and separately accepted the final field, tabs, filter panel and four selectors on 2026-12-21. The [shared row review](../003-shared-quality/plan.md#constitution-check) covers both approvals for team, pool and club results. |
| IV — Contracts      | Extend the canonical mobile root. Reuse existing representations and errors where meanings match; no editable contract copy or committed generated output. Boundary suites qualify generation; owning tasks qualify business behavior.                                      |
| V — Proportionality | Native search, transaction events, one scheduler and atomic aliases. No PIT lifecycle, durable outbox, distributed locks, custom relevance engine or separate operator UI. Alternatives and limits reside in [research](research.md).                                       |
| Prerequisites       | The accepted [F03 plan](../007-sporting-consultation/plan.md) and F02/F13/shared identity/access/privacy decisions supply the required boundaries. No unresolved design or product arbitration remains.                                                                     |

On 2026-12-22, the maintainer approved tighter spacing around the scrolling heading with unchanged typography and labels.

After design, F04 still owns the [visit and choices](data-model.md), F13 the shared controls and F10 the covered return. The [mobile contract](contracts/README.md#mobile-search-controls) reuses the generated options and existing routes. No HTTP, storage, index, configuration or permission change is required. No constitutional exception is required. Passing this documentary gate does not establish runtime compatibility. A failed qualification blocks adoption of the affected mechanism rather than permitting an invented workaround.

## Project Structure

### Documentation (this feature)

```text
specs/008-search-discovery/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/README.md
├── quickstart.md
└── checklists/requirements.md
```

### Source code

```text
contracts/http/mobile/discovery/  # Canonical search/read definitions
apps/backend/                    # Search application cases and OpenSearch adapter
apps/mobile/                     # Existing discovery queries and visit state
```

**Structure Decision**: Use the F13 applications and feature-first boundaries. Search consumes the sporting application API, not another module's JPA entities/repositories. Its engine port has a real external responsibility; no generic repository or query-builder framework is introduced. Generated interfaces, DTOs, clients and bundles remain build outputs.

## Matching and current data

F03's batched summaries load shared seasons, divisions and presentation through scalar projections, including logo presence without loading image bytes. The [common composition qualification](../003-shared-quality/quickstart.md#shared-backend-reads-images-and-authority) compares one and twenty candidates and retains current-city and visibility regressions; no application cache is introduced.

The backend indexes the [data model](data-model.md): current public/source full and short names, verified owner-scoped aliases and the permitted context for each resource. Teams and pools also index their format/gender labels and relevant division abbreviations. Abbreviations belong to the identified division; they are not global text substitutions or a reason to merge identities. Professional teams without a club have no invented club or city.

Use native `copy_to` to form two aggregate text fields from the permitted source fields. Normalize with standard tokenization, lowercase and accent folding, without stop-word removal or stemming. One aggregate indexes word prefixes using `edge_ngram`; the other retains whole words. Explicitly set the prefix field’s `search_analyzer` to standard tokenization, lowercase and accent folding only, matching the whole-word search analyzer. Prefix expansion runs only at indexing time, never on the query. Search submits the whole text to two alternative `match` clauses, each with `operator: and`: prefix matching, or ordinary whole-word typo tolerance (`fuzziness: AUTO`). Require at least one complete branch. Native optional boosts on exact names and direct whole-word matches favor them over context or fuzzy matches without promising an absolute ordering.

Configure prefix/token bounds to cover every accepted 200-character query after normalization, with original words preserved; no query truncation or separate token limit. The initial edge-gram range is 1–800 with the corresponding native `max_ngram_diff`; standard tokenizer maximum length is 1024. This allows accent-folding expansion without losing an intermediate prefix. Qualify these settings through the engine analyzer and end-to-end fixtures; weights remain ordinary tuning, not additional product rules. No per-token query decomposition, synonym/fuzzy workaround or custom scoring script.

All meaningful terms must match, possibly across fields. `eag ly` can match Eagles/Lyon through prefixes; `Volly Lyon` can use typo tolerance. Arbitrary combinations such as `Volly ly` are not guaranteed. Exact season/division/format/gender filters remain outside those text branches. Nonempty input that produces no searchable terms returns no textual matches, not examples or all documents.

OpenSearch supplies candidate identities, sort values and the indexed city needed for the internal current-value check. For each batch, F02 returns the visible identities with their authorized city, season and classification. F04 checks the selected filters and compares the indexed city with the authorized city, including absence. A city mismatch omits even a name match until reindexing catches up.

## Reads, pagination and examples

[Canonical contracts](contracts/README.md) add `GET /clubs`, `/teams`, `/pools` and `/sporting-search-options` to the existing mobile API. Public reads do not wait for account or Pro state. Optional maintenance bypass follows F12; invalid explicit bypass never silently becomes ordinary public admission. Use existing no-store headers and Problem Details, including the shared `AccessUnavailable` response for maintenance or ordinary dependency failure.

Nonempty text returns up to twenty results. Order by `_score` descending and a keyword UUID ascending, using native `search_after`; use one primary shard and zero replicas per resource index so ordinary scoring has no replica-selection variation. A cursor contains only the native score/UUID boundary through ordinary serialization. Validate parseable sort values; it grants no access and contains no retained search session. Clients continue with the same criteria; a cursor reused under different criteria may skip results, without bypassing current SQL visibility. Generated MVC binding owns declared query types, enum wire conversion and bounds; ignore unknown parameters instead of maintaining another query grammar. Empty text forbids continuation. Do not add a cursor signing service or persist result sets.

No PIT or snapshot is retained. Unchanged indexed data has a stable complete traversal, including beyond 10,000 results. Concurrent updates or an index replacement may change ordering: de-duplicate identities in the current mobile list and let ordinary refresh restart it. Refresh replaces a list only with its own new context, never appending old pages.

`ReadSearch` requests up to ten native batches of 200 candidates. For each nonempty batch it passes the candidates and the number of summaries it can still use to `HydrateSearch.current`. In one repeatable-read transaction, F02 checks the entire batch and F04 selects the first admitted identities in native order. F03 composes those identities up to the remaining page capacity plus one for textual lookahead, or just the remaining example slots. A batch with no admitted identities returns an empty selection without calling F03. An empty native batch needs no SQL read.

`ReadSearch` consumes candidates in the original engine order. When the next eligible candidate proves continuation, the cursor points to the last consumed candidate, which can be a stale hit immediately before it. At the ten-batch limit with no proven end, a textual page reserves its last eligible candidate for the next request. Fewer than two eligible candidates at that limit yield the ordinary retryable failure. Only proven exhaustion omits the textual cursor. The native request sets `allowPartialSearchResults(false)`. A timeout or engine exception yields a retryable failure through ordinary failure translation.

Every empty/whitespace-only read selects up to five currently eligible examples in stable UUID order, with no pagination. Current hydration and exact filters apply to the same bounded candidate traversal as ordinary collection reads. A later successful read may replace missing or changed examples with other eligible identities. Unchanged data remains deterministic; selection uses no randomness, personalization or geolocation. The mobile may reuse the same valid context's cached response on return or when clearing text, then accept a successful current replacement.

Search options come from current PostgreSQL viewability, separately for teams and pools: available seasons newest sporting start year first, and active divisions. The existing format/gender enums are shared. Absent season means all seasons; the mobile supplies the newest available season by default, including an already published future season. A successful catalogue reload reconciles unavailable choices under F04; a failed read preserves earlier choices.

## Projection lifecycle

`SearchIndexProperties` owns resource alias names for both `OpenSearchEngine` queries and `OpenSearchProjectionWriter` writes/publication. Environment prefix and existing alias values remain unchanged; the native bulk and uncertain-publication rules below remain authoritative.

Use one dedicated Spring `ThreadPoolTaskScheduler` with one thread in the serving backend instance. Both after-commit targeted work and full rebuilds execute on that scheduler, without a nested async executor. Relevant F02 commits submit identities or affected scopes; execution rereads current sporting state rather than indexing an event payload. Club changes reach dependent teams, division changes reach teams and pools, and participation/source visibility changes reach their affected identities. Score-only changes require no search update.

Schedule a full rebuild as soon as the application starts, then with a fixed delay of one hour after the preceding run completes. This configurable initial cadence is ordinary catch-up, not a freshness SLA. Failed targeted work, process interruption or lost in-memory submissions are recovered by the next full run. Log failed submissions and item failures through F13; no durable queue, checkpoint or per-operation retry state is added.

For a rebuild, create new generation indexes for all three resources, page through the eligible F02 rows in stable UUID order, enrich each page with the same vocabulary as a targeted update and send native bulk writes outside SQL transactions. Use the native aggregate bulk failure flag, retaining safe item counts on failure. Explicitly refresh the completed candidate indexes before atomically replacing all three aliases in one native operation. Never clear the active indexes first. Keep prior usable aliases on failure and start again at the next regular run. Tasks queued behind the rebuild subsequently reread current state and apply to the active aliases, so stale payloads cannot overwrite newer data. Current read guards still apply during the build.

Use short SQL reads; a rebuild is not a cross-resource business snapshot. Its temporary mixed-age projection is subject to the same current visibility guards and eventual catch-up as targeted indexing. Clean only inactive/temporary generations in this application's environment namespace, after a confirmed complete publication and a fresh alias read. An uncertain alias acknowledgement is a failed run, even if the switch already applied. Keep its candidates until the next successfully acknowledged full run; an old-state read cannot cancel an in-flight switch. Do not reclassify uncertainty as success through a second metadata protocol. A cleanup error is logged, not treated as a successful deletion or a reason to delete an active index. No persisted rebuild-state machine is required.

Only the serving backend process starts this scheduler and writes indexes. Non-web operator/migration invocations do not start it; their relevant data changes are covered by the next full run. One serving backend per environment owns these writes. [F13](../003-shared-quality/plan.md#hosted-packaging-and-delivery) supplies hosted resource topology; multiwriter coordination remains outside this plan.

## Mobile state and navigation

Each resource scene presents its first visible result or example rows through [F13’s initial content reveal](../003-shared-quality/plan.md#first-useful-composition). Search keeps the existing ownership of the shared field, the tab and filter rail, and the scrolling result heading.

Use native TanStack Query ownership and generated functions/keys in F05’s private client lifetime. One textual infinite query holds normalized type/text/filters and `pageParam` holds the server cursor. Examples keep their stable prefix plus normalized generated context, mounted observers and active/error-based `enabled` configuration; ordinary stale reads on tab return may replace cached selections, but a final failure waits for explicit Retry. Explicit bypass retains captured subject/account UUIDs. F13 owns the bounded eligible read retry and presentation contract. For each textual tab, the existing observer stays mounted and the public `enabled` callback permits automatic reads only for the active valid context without a final error. `staleTime: Infinity` reuses successful cached pages without a tab-return refetch; the `enabled` condition leaves failed recovery explicit. A successful active context can still reload through ordinary invalidation; an errored context waits for its explicit card/footer Retry or a new applicable key. This policy adds no freshness interval or new read trigger. Tab visibility does not cancel an explicit pending or paused text read. Local state identifies only the explicit UI action; Query supplies data, failure and actual activity. Real text/filter/account replacement retains native cancellation and original-owner isolation. Do not add subscription coordination, a second cache or an operation registry. Current choices initialize each sporting tab’s default; RHF owns the shared text and each sporting tab retains its applied criteria. No timer, Search refresh control or new foreground/network adapter is introduced. The Clubs reference consumes the approved shared foundation and [F13 native plan](../003-shared-quality/plan.md#repeated-interaction-conventions) under T206/T207; F04 T073 applies that unchanged presentation to remaining discovery consumers without reopening the reference design approval.

`SearchResults` consumes the [sporting row and its loading view](../007-sporting-consultation/plan.md#sporting-list-rows) for each resource type. Keep `uniqueSearchResults` and its UUID reconciliation. Supply the returned season label for every team and pool, including filtered examples. Use only the returned name and authorized city as club text. Indexed matches never add supporting text. The scene keeps keyboard dismissal, navigation and the existing list position for unchanged criteria.

The three resource tabs retain F13’s shared [PagedTabs composition](../003-shared-quality/plan.md#native-paging-and-scroll-composition), fixed tab rail and shared RHF query field. A final initial or full-reread failure replaces only that tab’s rows, heading with any loaded count and applicable filter action with the shared Error Card, retaining text, rail and unrelated tabs. Pending automatic continuation retains rows and footer progress. Final next-page failure keeps those rows, tab controls and the same native list mounted with `ListContinuation`’s compact error/Retry line. Footer Retry uses `fetchNextPage({ cancelRefetch: false })`, native next-page error/fetch state and the existing focus/authority/idle/remaining-page guards; automatic edge callbacks remain blocked after failure. Authorized pages/cursor remain in the one infinite Query and successful continuation appends the deduplicated response. This uses F13’s shared spacing and separate measured bottom spacer, without screen-specific continuation padding. Background work does not animate Retry and a suspended read shows no active loader. LegendList and the ordinary intrinsic feedback scroller keep native geometry and one inset. Principal initial/full-reread feedback retains its existing native host. A next-page-only failure never replaces the native list, so its ordinary position needs no capture or restoration. The shared pager measures the pinned controls and supplies the scene inset. The native content measures the results heading in its normal flow. The list owner keeps native geometry; no global offset registry or reserved feedback height is introduced. The existing scene reset key tracks applicable normalized text and list criteria. F13 defers changed inactive scenes behind their supplied previews until settlement. Search keeps Query observer lifetime and eligibility at screen scope. Same-context tab or detail return retains the scene’s native position and operation state. Keep current active-scene/Router guards for navigation and automatic continuation. [F13 T206/T207](../003-shared-quality/tasks.md#page-layout-and-feedback) solely own the Clubs reference implementation/qualification; [F04 T073](tasks.md#phase-6-user-story-5--understand-errors-and-retry-search-priority-p1) owns remaining discovery adoption.

Keep `SearchVisitProvider` in the ordinary Stack above the [Search root and two sheet routes](contracts/README.md#mobile-search-controls). The structural `(sheets)` group needs no nested navigator. The visit starts on Search entry and ends when `SearchScreen` unmounts. Retain the mounted visit, options observers and applied values while covered. Back alone does not refresh the options catalogue.

Use [F13’s intrinsic sheets](../003-shared-quality/plan.md#shared-page-composition) with one scroll owner including the actions. Compose four open `EntryRow` buttons in `SearchFilters`. Show the criterion above a slanted value sized to its text, including unrestricted values. Keep the circular icon, disclosure and accessible name and value. Administrative fields retain their criteria.

Use the adaptive action layout for “Réinitialiser” on the left and “Appliquer” on the right. Keep natural button widths at opposite ends and stack full-width when necessary. Match the loading pair to that layout. Keep the existing default for other callers.

In `SearchFilterChoice`, compose `SelectionRow` directly without a group panel. Use a single checked radio row, including when unrestricted. Keep the icon decorative and every option label plain, including the unrestricted choice. For divisions, use the existing F03 `SportingLogo` through its public boundary with a ring in the supplied division color and the same slot for missing or failed artwork. Reserve the neutral division icon for the unrestricted “Tout afficher” option.

Let `SearchToolbar` dismiss the keyboard. `SearchScreen` selects `visit.editing`, requests the existing options refresh and opens Filters. Initialize the RHF draft in `SearchFilters` alone, once per opening when applied values are available. Remove the duplicate reset in the press handler. A pending initial selection is distinct from All. Returning from a choice or assistance keeps edits. Selection updates one field and returns. Reset copies the [current defaults](data-model.md) into the draft. Only Apply commits reconciled criteria to the originating tab. Other dismissals discard edits without confirmation.

Let `useSportingSelection` initialize each tab only after its current options read succeeds and becomes idle. Keep Query’s `isFetchedAfterMount` check so paused reads cannot initialize a new visit from cached values. Use `reconcileSearchFilters` for current [applied and draft values](data-model.md). Only successful options can invalidate a choice. On options failure, both sheets keep the draft, mask dependent controls and use `ReadFeedback` with the original query and Retry. Close or Back stays available. Invalid choice parameters have no Retry. Suspended reads do not show active progress.

Native query keys isolate superseded text/filter contexts and F05’s private client isolates principals. Final additional-page failure keeps that tab’s content, controls and native scroller mounted with shared footer Retry while its Query keeps authorized pages/cursor. Footer Retry resumes the failed cursor; native freshness and owner invalidation remain ordinary reads without Search refresh controls or a background trigger. Detail refusal purges its own sensitive values without rewriting neighbouring search pages; retained public rows await their own server read. Actual exhaustion removes continuation without an end label. No dispatch timestamps, global subscriptions, transitive projection surgery, persistent history or second result store is required.

Use `PagedTabs.renderTabBar` to place `SearchToolbar` above Teams, Pools and Clubs. Keep one matte, rounded `SearchField` with “Rechercher” and its existing clear action. Use the settled tab to show `FilterButton` for Teams or Pools unless initial or full results have failed. Use `hasChangedFilters` for both the neutral dot and accessible active state. Neither text nor the draft contributes. Use one scrolling `SearchHeading` for the preview, examples and results. Center the existing label vertically in a minimum of 28 pt on iOS or 28 dp on Android, allowing it to grow with the text. Keep the navigation type style and inline count. Preserve the separate Empty reset.

Keep Back and shared shortcuts off this root. Deliver the [F10 access change](../012-reports-feature-suggestions/plan.md#access-and-presentation) and [F15 Profile entry](../015-in-app-announcements/plan.md#summary) together. Search has no announcement check of its own.

A confirmed [F10 report](contracts/README.md#existing-support-navigation-boundary) leaves the Search visit mounted. Account changes and global access restrictions retain their existing invalidation rules.

F03 identity-based destinations share F11's opening counter; filtering, scrolling and returning add no interstitial trigger. F13 FR-039/A37 owns the main capsule on Search and sporting details, ordinary Back history and root reselection. The mounted visit, Query and native list keep valid context and position; no global context/provenance registry, navigation snapshot, parallel cache or scroll-restoration protocol is introduced.

## Operations and validation

Run [local OpenSearch](quickstart.md#local-search-infrastructure) with verified TLS and backend privileges scoped to its search data. The backend owns search access. Treat indexes as projections and rebuild them from PostgreSQL after recovery.

Search indexes are rebuildable derivatives of authoritative PostgreSQL data. Local reconstruction verifies current restrictions and complete aliases before search is usable. Existing application logs/metrics expose failed targeted/rebuild work and last successful rebuild; no external alerting or infrastructure backup policy is selected. Exclude query text, city values, credentials and raw engine/provider payloads from telemetry.

[Research](research.md) records decision rationale; [quickstart](quickstart.md) defines engine/client, business, native and local reconstruction validation scenarios. Apply [F13's proportionate qualification model](../003-shared-quality/plan.md#proportionate-qualification): deterministic Query/session tests prove response ordering, cancellation and account/bypass separation; native clients exercise ordinary transitions and representative changed compositions. T010's real engine/backend/generated-HTTP integration proves exhaustive unique traversal of 47 and more than 10,000 unchanged eligible identities, consumed-cursor boundaries, current restrictions and current rereads after generation changes without a snapshot promise. T032 reuses that evidence and rechecks only changed integration boundaries; it does not require full-volume mobile traversal. Compatible iOS/Android clients qualify remaining representative pagination, retained-list append failure/footer Retry, exact namesake opening and valid return/position with the final Search controls. Consume F13 T207's Clubs reference and T218/T219's shared continuation evidence at their demonstrated scope. F03 destination refusals and F11 actual advertising counter/provider outcomes remain independently qualified; controlled navigation or SDK I/O cannot complete them, and their pending outcomes do not invalidate engine exhaustion. Record integration and native results separately, reuse evidence only within its demonstrated source/runtime/configuration boundary, and keep missing outcomes with their owners. Run the [README verification commands](../../README.md#verification) for affected boundaries; [tasks](tasks.md) track the remaining work.

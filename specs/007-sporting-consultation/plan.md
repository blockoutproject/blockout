# Implementation Plan: Sporting consultation and navigation

**Spec**: [spec.md](spec.md)

**Input**: [spec.md](spec.md), [F02 sporting data](../002-sporting-data/plan.md), [F06 personal selection](../009-following-personal-feed/plan.md), [F09 entitlements](../006-pro-subscriptions/plan.md) and [F13 shared presentation](../003-shared-quality/plan.md).

**Status**: Design approved. [T270–T282](tasks.md#phase-dependencies) cover the remaining mobile work and native checks.

## Summary

Use one calendar for Upcoming and Completed on Home, Club, Team and Pool. [F06](../009-following-personal-feed/spec.md#shared-season-and-navigation) owns personal season selection. Club retains its own. Preserve [F13 navigation and paging](../003-shared-quality/plan.md#native-paging-and-scroll-composition), the existing public reads, provider boundaries and permissions. Match consumes the existing result and contribution states. No new live data, classification or acquisition work.

## Technical Context

**Language/Version**: Java 25/Spring Boot 4.1.1 and TypeScript/Expo SDK 58, React Native 0.88 and React 19.3.0, under the [F13 baseline](../003-shared-quality/plan.md#technical-context).

**Primary Dependencies**: Spring Data JPA/Hibernate, PostgreSQL time-zone operations, Expo Router, TanStack Query, Legend List 3.9.1 and the F13 generated HTTP boundary. `react-native-maps` 1.27.2; `react-native-pdf` 7.0.5 with its native dependency/configuration described in [research.md](research.md). Exact integrated package compatibility remains a native qualification gate, not permission for an implicit upgrade.

**Storage**: Existing F02 PostgreSQL facts and qualified document references; memory-only mobile query state and temporary PDF cache files. No separate consultation store or PDF archive.

**Testing**: JUnit/Spring MVC/Testcontainers PostgreSQL, generated Java/TypeScript consumer checks, Jest Expo/React Native Testing Library, repository documentation checks and native device scenarios. [Quickstart](quickstart.md) defines runnable validation scenarios and expected outcomes.

**Target Platform**: Existing Linux backend/collector, native iOS (minimum 16.4) and Android under F13/F14.

**Project Type**: Public read capability within the modular backend and existing mobile application; targeted collector enrichment of document references.

**Performance Goals**: No benchmark, load/capacity or monthly availability programme. Preserve accepted domain boundaries and collection cadences.

**Constraints**: Public consultation is free; only the backend writes business data. No provider call inside a SQL transaction, persistent mobile business cache, automatic replay, generic batch endpoint, map-failure detector or PDF rendering engine.

**Scale/Scope**: Four resource pages, calendars, standings, participant maps, qualified links and three document kinds. F06 following, F08 contributions, F10 reporting and F12 permissions retain ownership; this plan does not design their remaining operations.

## Constitution Check

| Principle         | Assessment                                                                                                                                                                                |
| ----------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| I — Specification | F01/F02/F03 own document qualification, sporting facts and public presentation respectively.                                                                                              |
| II — Ownership    | F01 acquires references, F02 accepts facts/associations, F03 presents them; dependent concepts retain their owners.                                                                       |
| III — Design      | Approved sporting patterns use the [shared presentation](../003-shared-quality/spec.md#evidence-scope). Scope and verification follow below.                                              |
| IV — Contracts    | [Existing interfaces](contracts/README.md#interaction-choices) suffice. Public responses carry no private action state.                                                                   |
| V — Simplicity    | Ordinary queries, library cache configuration, native maps and PDF rendering; no replicated read model, scheduler, custom cursor store or recovery subsystem.                             |
| Prerequisites     | The accepted [F02](../002-sporting-data/plan.md) and [F09](../006-pro-subscriptions/plan.md) plans supply sporting and entitlement boundaries. The applicable design scope appears below. |

**Direction approval.** The maintainer approved the common sporting identities and collapse, Home calendar, list standings, Map selection, Club Infos and Match composition. The [shared rows and controls](../003-shared-quality/plan.md#constitution-check) retain their owners.

**Final design approval.** The 2026-12-29 review covers the eight calendar views, Club, Team and Pool, list-only standings and the existing geographic Map, Match and its integrated stream action. [F08](../010-live-contributions-moderation/plan.md#mobile-state-and-failures) retains contribution authority. The before/after design checks require no new storage, API or dependency. Approval covers appearance, with [native checks](quickstart.md#validation-scope) still required.

## Project Structure

### Documentation (this feature)

```text
specs/007-sporting-consultation/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/README.md
└── quickstart.md
```

### Source code

```text
contracts/http/mobile/consultation/   # Canonical public resource contracts
contracts/http/ingestion/            # Existing collector/backend boundary
apps/backend/                       # Sporting read cases and HTTP adapters
apps/collector/                     # Existing adapters; document references
apps/mobile/                        # Thin routes, sporting queries/maps/PDF reader
```

**Structure Decision**: Follow the existing F13 applications and F02 domain boundaries. Add cohesive sporting use cases and mobile components in their owning modules, without a service per resource or a generic screen engine. Generated interfaces/DTOs/clients remain build outputs.

## Backend reads and ownership

`ReadSportingResources` composes detached batch summaries for direct reads, relationship lists, Search, calendars and notification match hydration using the same owner rules. Match inputs carry scalar participant identities; the shared presentation batch supplies their current names and logo links without fetching team/club image-bearing entities. Scalar projections supply current names and logo presence without loading image bytes; actual binary reads retain their own authorization and storage boundary. The [shared composition plan](../003-shared-quality/plan.md#sporting-read-composition) owns the technical pattern and verification requirements.

The backend supplies the mobile API. F02 owns identities, classifications, source/manual effective values, result interpretation, visibility and stored references. F03 owns presentation projections and calendar categories. Return public summaries needed by cards and relationships in their read response; do not expose editing revisions, source contact fallbacks or user follow state in public data.

Match detail evaluates [F02 visibility](../002-sporting-data/spec.md#visibility-history-and-recovery) once in a read-only repeatable-read transaction. It maps the summary and accepted details from the same match loaded with its pool context by the existing presentation query. Compose the calendar, documents and stream in that snapshot. LNV matches expose only a usable professional URL accepted by F02, without a contribution ID. Other matches resolve the [F08 active link](../010-live-contributions-moderation/plan.md#interfaces-and-compatibility) with its exact version ID. Preserve [F02 schedule and result meaning](../002-sporting-data/spec.md#sources-results-and-time), including a known date without a confirmed instant. Batch summaries continue to hydrate only their summary facts.

F03's team summaries consume [F02 professional context](../002-sporting-data/plan.md#professional-context) independently of the optional club relationship.

Use resource reads for club detail, club teams by season, team detail, pool detail, pool standings, pool participants, filtered matches and match detail. Document and logo subresources deliver their binary content. The [contract notes](contracts/README.md) identify canonical sources and consumers; no endpoint is added merely for an individual screen.

Pool standings, pool participants and club teams check the current F02 resource once before composing the requested section. Each read hydrates the presentation it returns. Standings preserve the accepted availability, official columns and row order, partial values and observation time. A visible pool with no retained table returns unavailable standings. A hidden pool returns NotFound. A valid retained table remains readable after a supplier acquisition failure. F01 owns the independent acquisition diagnostics.

An ordinary request is public and must not wait for account/Pro state. Signed-in Team/Pool page composition additionally requires the applicable holder’s F06 Follow read under FR-029; this presentation prerequisite adds no private field or authentication requirement to the public endpoint. Each tab’s own read remains outside common admission. Explicit maintenance bypass uses the existing F12 header and valid authorized account; invalid credentials do not silently become public admission. Unknown/hidden resources return ordinary NotFound without revealing retained data. Known restrictions apply to reads, relationships, images and PDFs. Return `Cache-Control: no-store`; F03/F05 govern mobile memory retention rather than HTTP caching.

## Calendar selection and consistency

`MatchPresentation` owns the elapsed completion delay and date-only civil zone used by both Java classification and native database selection. They share these domain thresholds without replacing SQL predicates with in-memory filtering.

Each request selects exactly one club, team or pool. A club includes its selected season. Category and IANA grouping zone are explicit. Admit the public selector using current F02 visibility, then select seven complete nonempty display days and their matches in one short read-only repeatable-read transaction. Hydrate the summaries of the selected matches. Use JPA/Hibernate projections with PostgreSQL time-zone functions where needed.

Both calendar queries apply current match visibility directly to the selected match. Inbox reads use the same predicate through the existing subquery of visible match IDs.

A definitive result enters Completed immediately. Otherwise use kickoff plus six elapsed hours, or the next day at 00:00 Europe/Paris for a date alone. Missing dates are hidden. Known instants group in the requested zone; date-only values retain their sporting date. Upcoming days ascend, Completed days descend; stable pool ordering, known times in the traversal direction, unknown times last, and UUID tie-breaks keep equal values deterministic.

Return the next exclusive day boundary only when further eligible days exist. There is no total count, signed cursor, retained server snapshot or overall cap. Concurrent moves can leave a match outside the traversed portion until refresh; mobile deduplication uses match identity. Refresh reconstructs current groups rather than reconciling every change incrementally.

## Mobile state and navigation

Sporting scenes and independent Match sections use [F13’s initial content presentation](../003-shared-quality/plan.md#first-useful-composition). Identity above the tabs is shared by the scenes.

Use one native `SportingLink` for each complete calendar match card and a separate Pool link on the group heading when it leads to a different Pool. `SportingLink` delegates the exact resource ID to `useSportingNavigation`, which preserves ordinary stack history and releases the route through F11’s existing admission and advertising owner. The Match detail owns its Team and Pool links. Match context inside contribution forms remains informational.

Pool headings wrap fully in all calendars. Only Match limits the heading to two lines with an ellipsis. All expose the full accessible name. Participation entries wrap fully.

Expo Router routes carry resource UUIDs. TanStack Query owns memory state keyed by resource, selected season/category, grouping zone and applicable account/bypass context. Common page information loads on opening; tab-specific reads retain their displayed-scope admission. Returning to retained pages preserves selection and independent native scroll positions without promising process-restart persistence or precise restoration after content changes.

Club, Team and Pool share one centered, collapsible identity above the tabs of [F13’s pager](../003-shared-quality/plan.md#native-paging-and-scroll-composition). Use native wrapping for the name and available badges in [FR-033 order](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). Keep the circular logo slot and the same geometry for loading. Give Follow and the count one continuous surface. Keep the eight-point rim independent of the platform touch target and join it to the page on both sides.

`SportingTabs` supplies the same [admitted identity](data-model.md#ownership-and-persistence) to `SportingCrest` in the expanded content and in the compact `PageHeader` beside Back. Display the full accessible labels and retain the compact logo skeleton. On Team, render the optional `SportingLink` to “Le club” below the badges with its own touch target. On Club, format the permitted city and postal code as a passive badge, e.g. “Niort (79000)”. Omit absent parts.

Club shares one season selection and sheet across Teams and both calendars. A season change resets only those three tabs. Preserve the selected tab and the Infos position. Derive the Teams heading count from the successful list for the current season. Team uses the exact pool UUID for each participation tab and its link. The published name and any missing phase label are display text only. Keep the Club season selector, Team participation link and calendar dates in their respective scrollers. The selector and link remain usable if the independent list or calendar fails.

Use [F02’s effective division inputs](../002-sporting-data/plan.md#consumers-and-approved-design) and [F13 tokens](../003-shared-quality/plan.md#tokens-and-appearance) for the identity gradient, active tab, division and score badges. Team keeps its classification across participations. Each pool group and Match uses its own division. Club uses the neutral gradient. Preserve `readableGradient` and the solid fallback for contribution and moderation ribbons without altering the authored palette.

Sporting calendars use ordinary observer eligibility and local `staleTime: Infinity` to retain their traversal on tab return: an inactive or known-error observer does not start a new read solely from reactivation. Explicit Retry calls that same observer’s `refetch` or failed `fetchNextPage`; Query retains its operation and cursor without a subscription coordinator. Pull and successful Empty refresh keep the existing grouping refresh and its explicit current-zone change. The calendar presentation uses its existing Query key as React identity: changing criteria replaces only its native viewport and local refresh/feedback state, while the Query reader and grouping-zone owner remain mounted above it. Under [F13’s current paging qualification](../003-shared-quality/tasks.md#native-paging-and-navigation), qualify empty/prefilled caches, first display, retained reentry and actual native map positions; preserve original-context checks for pagination feedback and delayed navigation. Native event binding remains under the shared pager qualification rather than a timing protocol in F03. Club Infos uses its detail response directly in `PageScrollView`/`PageContent`, retaining native pull, collapse and bottom clearance without an empty list/header composition. Use the [shared Profile rows](../003-shared-quality/plan.md#account-basic-lists-and-contextual-sheets) under the contact heading. Keep location independent of contact availability. `club-location.tsx` renders the permitted detail point through a passive native MapView/Marker preview with the existing platform provider and native attribution; it adds no request, GPS permission or camera-state owner. Dynamic basemap tiles and effective club artwork replace the design fixture imagery; the existing native handoff owns external opening and failure feedback. Club Teams remains a real `PageList`; independent Teams/calendar queries are not common prerequisites. A failed email opening stays brief feedback on the originating Infos action through the existing native-handoff owner, without replacing Club content.

Only detail and the applicable F06 relationship or Club season gate the destination (FR-029). Guests need no Follow read. Keep counts, artwork, optional Map statistics and all tab content independent. A refusal withdraws the affected data. A technical failure keeps authorized data in Query and presents Error in the affected scope.

Keep the native hierarchy mounted in `sporting-initial-composition.tsx`. Apply `isResourceReadRefused` to the detail error alone so that only a confirmed refusal marks the page as inaccessible. Keep relationship and technical failures distinct from that refusal. Use each mounted scene’s existing Query and grouping zone, including the default tab. Reuse [F13 read feedback](../003-shared-quality/plan.md#repeated-interaction-conventions). A successful standings response declaring unavailability (HTTP 200) permits manual Retry without automatic error retries.

Use [F13’s bounded native Query read policy](../003-shared-quality/plan.md#frontend-server-read-conventions) and generated keys. Explicit refresh retains content during its real active request; final failure presents Error in that content scope while Query retains authorized data. An explicit pull in the retained zone uses the calendar observer’s native infinite refetch. It starts at the first page, supersedes an in-flight continuation and can reread every retained page. A loading-zone change immediately selects a new key with normal loading/error presentation, without a manual observer or success-only adoption. Preserve complete server days, exclusive continuation, source-time semantics and deduplication. Display-zone changes may format existing rows before explicit regrouping. Calendar cards showing kickoff and the informational contribution context use the shared time formatter directly. Native Intl supplies absolute French dates and known HHhmm times. Common details and sibling tabs keep independent owners; invalidation targets its affected consumers.

F05's SDK principal owns a private React/Query lifetime; generated resource/season/category/zone keys isolate selections. Captured credentials prevent another principal from authorizing a delayed request; teardown does not undo an issued native/server operation. Purge the exact resource's sensitive data on 401/403/404, including contacts and match location/referee facts, so a later technical failure cannot resurrect it. Public summaries and notification titles may remain until their own ordinary read or refresh; their destination still reads current server authority. A public refusal does not rewrite F06 collections or F07 Inbox pages. Refusal handling withdraws the actual sensitive resource and F08 forbidden private owner content; no transitive public-refusal propagation, cache timestamps or mass page rewriting is required. Public content remains independent of Pro and F11 alone owns eligible openings.

On Team and Pool, [F06’s Follow action](../009-following-personal-feed/plan.md#mobile-state-and-failure-handling) shares the route’s single relationship read. The public count remains independent. Fit the rounded surface to their wrapping row with equal padding. Club shares the rounded upper edge above the tabs and has no follow row.

Keep [F10 screen reporting](../012-reports-feature-suggestions/plan.md#access-and-presentation) tied to the attempted resource type and UUID, including during loading or failure. Keep F08 link reports separate. Use the existing `PresentationEntry` for authorized edits. Admission and writes remain with [F02](../002-sporting-data/plan.md#presentation-administration-and-locality).

Calendars consume [F13’s read and continuation convention](../003-shared-quality/plan.md#repeated-interaction-conventions): automatic pending continuation retains rows and footer progress; final next-page failure keeps the same authorized days, controls, sticky-date native list and scroll position with the shared compact error/Retry line. Explicit footer Retry uses `fetchNextPage({ cancelRefetch: false })` and the Query’s failed cursor, keeps the list through active loading/repeated failure and appends success with existing deduplication. Native next-page error/fetch states distinguish this from initial/full-reread failure, which retains its scoped card and same-card Retry. First active pending reads use the shared date, pool heading and fixture layout with neutral placeholders under FR-016. Disabled, idle and suspended observations show no artificial active loader. An explicit pull keeps content and native progress only while its actual read is active. Background work never animates the card action. Error/Empty placement keeps one inset, intrinsic overflow and native scrolling/header collapse under [F13](../003-shared-quality/plan.md#native-ui-and-approved-design).

### Match presentation

Keep the summary and all set scores in the existing `PageScrollView`. Share the division gradient, round artwork and score treatment with the sporting identities and calendar. Use equal flexible team columns around the intrinsic center. Keep the two Team links in the summary and the exact Pool link in “Informations”. Reuse Club’s open rows and F13 section spacing. Omit absent sections and their gaps.

Use [F13’s opaque sporting header](../003-shared-quality/plan.md#native-paging-and-scroll-composition) with the existing page offset. In the compact `PageHeader`, reuse the summary’s `matchStatusLabel` between the ordered logos and in the accessible title with both team names. Retire the separate `matchHeaderLabel` score formatter.

Place `MatchLinks` at the curved transition, before available sets. Use [F08’s entry](../010-live-contributions-moderation/plan.md#mobile-state-and-failures) for ownership, optional eligibility, report and history. Withhold viewing until indispensable ownership is resolved. A failed required read uses Match recovery. Optional eligibility failure leaves public content usable. Preserve the existing safe URL and native handoff for the displayed version. Guests keep public viewing. Professional links stay independent.

Use one ordered set sequence and size the groups from available width and enlarged text. Keep five together when legible, otherwise balance them under [FR-019](spec.md#results-standings-and-maps). Retain accessible set numbers and team order without duplicate team links. Remove unused panel, artwork and loading branches as their last consumers move.

### Calendar presentation

Use the [single-column layout](research.md#home-calendar) for all eight calendars and their loading states at every text size. Preserve `calendarRows` keys, the `PageList` inset, the first pool’s reveal key and one recycled cell per match. Format the supplied civil day with French `Intl` in UTC. Keep the year in the accessible heading.

Each `CalendarPoolGroup` cell carries one match. Only the first cell renders the heading gradient. Continue the same tint between cards. Wrap the name and [available badges](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) next to the logo. In `CalendarMatch`, keep [qualification](data-model.md#calendar-derivation) above equal flexible team columns around a bounded intrinsic center. Stretch both columns to the taller name and align the logos. Derive the visible and accessible values from the same result or schedule. Announce each qualification once.

During pagination, keep loading and retry in a single temporary row outside the reveal sequence. Replace it with the next page in the same list update. Removing a separate footer first can shorten the native scroll range and move the last visible match on Android.

### Sporting list rows

Use one open row and matching loading state for Search, Following and Club Teams. F03 owns [row data](data-model.md#sporting-list-rows) and rendering. Update all six uses together. Remove the superseded card layouts, supporting subtitle, Club-only rail and unused styles and tokens. Preserve unrelated uses of the same media and decoration.

Use the [shared layout](../003-shared-quality/plan.md#shared-page-composition) and [row contract](contracts/README.md#interaction-choices). Render the public name first. Use the same division color for the logo ring here and in Search filters. Use the available labels in [F13 FR-045 order](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). When the division is absent, keep a neutral slot and the other known facts. Use a fine neutral ring and a neutral city badge for clubs. Keep the badge text readable in both themes and allow for its inclined background when it wraps. Center a name with no details. Give the whole row one link role and label it with the visible facts. Preserve the passive image alternative. The active scene opens the exact resource through `useSportingNavigation` and F11 admission.

Show the contained, borderless logo without decorative artwork. Until the logo appears, show the [FR-033 glyph](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) on an opaque themed surface. A pool without a division keeps that fallback without a logo request. Preserve the existing logo surface for loaded artwork. Keep source withdrawal, maintenance bypass and image lifecycle in the current media owner. Leave other media presentations unchanged.

Repeat the same neutral row skeleton within each existing `LoadingGroup`, including the Search preview and Following’s initial account wait. Once text is available, only the logo slot can change as artwork arrives. Keep `PageList` measurement, recycling, keys, reveal, refresh and continuation with each list. In `ClubTeams`, show the selected season once in its scrolling header. Reuse the team projection and omit the row season. See the [layout decision](research.md#sporting-list-rows).

## Maps and documents

Maps use Apple on iOS and Google on Android through the selected native library. Marker data comes from visible participations and reliable F02 club coordinates, independently of standings. The point uses the current permitted club address or silent municipality fallback under [F02](../002-sporting-data/spec.md#presentation-administration-and-club-location); the existing public point JSON is unchanged and exposes no precision/fallback flag. A professional team without a club supplies no point. Group exact identical resulting coordinates for selection, including a shared municipality fallback; keep nearby points separate without rounding, displacement, GPS, dynamic clustering or a persistent geographic cache. A shared marker opens a bounded chooser with named team actions. Reuse `EntryGroup` and `EntryRow` for those actions. A singleton opens the team card directly. The chooser and card use the same overlay and Close control. Accessible marker and chooser wording refers to the shared location. No approximation badge or explanatory caption is introduced. Preserve zero/partial coverage and independent information; native provider behavior owns basemap loading without a custom detector.

[FR-024](spec.md#results-standings-and-maps) keeps every Map state at `fullHeight` below the opaque, collapsed Pool header and pinned tabs. The native MapView fills the remaining viewport and extends behind the floating tab bar and eligible offer. Use the existing measured bottom chrome and safe-area clearance for map controls, overlay and native attribution, without reserving that space from the basemap. There is no repeated title, coverage count or gradient. The visible map owns pan, zoom and marker selection directly. The visible tab rail returns to another scene. Set `swipeDisabled` from `participantRead.interactive`. Start the participant observer at the first settled Map visit and retain it across tabs for display and Retry. Keep the existing standings read, retained selection, same-card Retry and native Map action. Keep one floating overlay with the calendar card shadow. A team card groups identity, optional standings number and points with Close, followed by the published record and one full-width shared “Voir l’équipe” action with a trailing chevron. The bounded native scroll body keeps large identities, the record and action reachable. Camera fitting retains positive layout/readiness, initial/explicit framing, the single-point envelope and late zoom/navigation guards. Selection, dismissal and text changes do not recenter. Participant refresh retains the current camera, while Show all clears selection and reframes current coordinates. Native attribution stays visible and usable.

Map’s dedicated refresh uses the shared icon action and actual native progress while its explicit participant/standings requests are active. The map retains its native hierarchy, camera and valid local selection during the explicit read. The participant Error card owns its scoped Retry, and the empty state owns its existing contextual action. A technical participant failure covers the retained map with the Error card while opacity, pointer and accessibility exclusion hide its content without collapsing its native bounds. Refused data is still withdrawn and its map unmounted; no camera mirror is introduced. One standings observer beside the participant observer keeps the existing generated key and current private client. Its own `refetchOnMount: false` and `retryOnMount: false` reuse a known table, error or active attempt; a never-read error-free query may still make its first read. An unambiguous exact team UUID selects its published row and one-based display number under FR-020. Use the shared points-column selection for any published points value. Project played/won/lost only from an unambiguous literal column family in [map research](research.md#native-maps), preserving partial or special values and unknown dashes. The proportional bar requires three nonnegative safe integers, positive played count and won plus lost equal to played. Explicit Map refresh reads both existing resources through Query primitives, without atomicity or another state machine. A failed participants read owns the Map content card; failed/unavailable standings leaves markers and team navigation usable with the simple “Bilan indisponible” record line. Normal non-publication retains normal record absence. Current refusal purges its addressed resource; marker selection starts no read. Remaining map adoption and [native qualification](quickstart.md#native-map-cases) keep their sporting task owners.

Match details project the qualified calendar URL of the exact pool from F01/F02. The FFVB destination is its official pool calendar; the LNV destination is its official phase calendar and may be shared by several groups in that phase. The existing `officialCalendarUrl` and native Source action handle both. A match without a usable value omits the action.

Information sheets are independent of results. Scoresheets and professional statistics PDFs require the published definitive result and their own qualified reference. An official result is definitive unless contrary source evidence exists; no extra confirmation stage is introduced. The statistics PDF is read as a document, not parsed into a new product feature.

F01 reads the applicable LNV XML index once per eligible pass solely for document codes. Explicit verified team associations, season/championship context and unique exact participants/date qualify the link to the DataProject match. Preserve an established association through rescheduling until a qualified explicit withdrawal removes that named reference; never substitute this code for match identity. Missing mappings or unsupported historical coverage mean no reference. Published DataProject PDF links are extracted by ordinary HTTP form navigation; no browser runtime, guessed blob URL or extra scheduler.

Match detail applies document eligibility to the facts already loaded for the response. It returns eligible kinds in information, scoresheet and statistics order with their backend paths. A direct document request makes its own current F02 visibility check, applies the same eligibility rules and builds the requested locator in a short read transaction. After the transaction ends, the PDF client validates the actual origin and fetches with bounded HTTP requests, approved redirects, PDF validation and safe errors. The caller supplies only match identity and document kind. No supplier body, URL credential or personal detail enters logs. No archive, durable download job, URL-renewal workflow or automatic retry.

Keep the full-screen reader subject to Match access and document eligibility. Keep the current match and document kind in the authorized visit. Verify on both platforms that assistance opens above the reader and that return preserves the download, native reading position and local file. Losing focus alone cannot dismiss the reader. Closing, removal or loss of eligibility releases the attempt. Use the current reader or link-opening failure to identify the relevant action and known match UUID for a confirmed [F10 report](../012-reports-feature-suggestions/contracts/README.md#mobile-entry-and-origin). Exclude URLs and document bytes.

The mobile shared transport owns download cancellation and error handling; successful binary data goes to a temporary Expo cache file. Await the native file write before handing its local URI to the full-screen native PDF reader, then recheck cancellation. A rejected write or cancellation removes the owned partial file. Cleanup occurs at close/failure and cold start for leftovers. JSON validation remains at the F13 boundary; binary responses intentionally bypass JSON parsing. Reading adds no separate reader-app dependency, offline guarantee or export action. The existing native download/file and decode states supply progress: initial active loading uses the shared skeleton; after failure, minimal explicit Retry intent keeps the Error Card mounted and occupies its button only while that operation is active, including when the owner returns internally to loading. Renewed failure restores the available button; success exposes the renderer. Close/Return remains reachable and invokes the same cancellation/cleanup owner. Image fields and attachments display passive media under F13 FR-033. They have no enlarged-image viewer or corresponding modal/action owner; their features retain selection, replacement, removal, drafts, files and authorization. Optional sporting artwork uses its existing image fallback with readable names and no media recovery notice. Profile and administrative logo owners retain applicable request/validation feedback, resource-owned refusal withdrawal, drafts and file lifetimes.

## Design and validation

`sporting-calendar.test.tsx` covers labels and result states. `personal-screen.test.tsx` covers simultaneous fixtures, exact links and loading on Home. Verify [the common calendar](quickstart.md#complete-day-calendar-qualification) and [personal selection](quickstart.md#home-calendar) separately.

Extend existing sporting-page and pager tests for A01, A02, A04–A06 and A35. Assert retained selection and context across the [Club to Pool journey](quickstart.md#compact-sporting-headers), scoped recovery, confirmed follow changes and control roles. Check geometry, contrast and gestures on devices.

Keep `PoolParticipationLink` compact, with equal clearance, fixed round logo, muted chevron and wrapping title. Preserve the platform touch minimum, full accessible name, exact pool UUID and active-scene navigation.

Team and Pool use the same standings list and loading geometry under [FR-020 and FR-024](spec.md#results-standings-and-maps), with no layout state or preference. Use each row’s one-based index in the full response for the rank badge, accessible rank and color. The selected team on Map uses the same rank for an exact match. The list and loading rows share a minimum rank width that grows with the system text size. Keep Team’s division-colored marker outside that column. Use secondary text sizes for played, won and lost counts. Wrap between badges and keep each number with its letter. Use the existing [versioned crest](research.md#native-mobile-query-ownership). Select published points and played/won/lost counts by supported column aliases for both visible and accessible labels. [F02](../002-sporting-data/spec.md#official-standings) retains all published values.

Use [Match checks](quickstart.md#match-recap-and-missing-facts) with the actual [F08 role cases](../010-live-contributions-moderation/quickstart.md#reads-and-mobile). Check handoff, failure and ownership changes without granting new rights.

The document-reference exception is part of the F01/F02 owning specifications and contracts, preserving sporting authority, observation ordering and partial-success semantics. New reference acquisition does not claim a fresh result or reset old-field freshness. Public projections suppress forbidden contact values; F11 manual handling of other personal-data requests does not become a generic durable suppression mechanism.

Keep Map and document provider checks separate. Use F13 loading and scoped recovery with Back or Close available. The [design approval](#constitution-check) does not certify native execution.

Apply [F13 proportionate qualification](../003-shared-quality/plan.md#proportionate-qualification) to changed sporting boundaries. Deterministic tests own selected-zone and date-only meaning, captured calendar context and asynchronous refusal/cancellation. Backend classification/calendar tests retain the sporting DST boundaries; mobile consumers prove current-zone integration without repeating the Intl conversion matrix. Compatible native clients, including simulators and emulators that exercise the actual native mechanism, qualify formatting, participation-title wrapping and representative map/PDF integration. T040 qualifies actual map rendering, gestures and provider behavior with the relevant native configuration. T058 owns PDF functional and authorized source-relay qualification, and T090 owns the remaining renderer and lifecycle observations. Use physical hardware for a specific observation only when the compatible virtual client cannot exercise it. F13/F14 own exact signed-release and upgrade evidence. Run the README documentation and affected application checks on the final tree and verify local links and owner/consumer consistency. These checks establish no product runtime or native qualification.

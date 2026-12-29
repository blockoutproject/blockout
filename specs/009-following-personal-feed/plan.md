# Implementation Plan: Following and personal feed

**Spec**: [spec.md](spec.md)

**Input**: [spec.md](spec.md) and the accepted decisions recorded in [research.md](research.md).

## Summary

Home shows Upcoming and Completed. Following shows Teams and Pools. Both use the same account-scoped season, the shared page controls and the existing personal queries. PostgreSQL owns follows. Reads derive public counts and the feed. Keep the existing API and Query lifecycle.

## Technical Context

**Language/Version**: Java 25 / Spring Boot 4.1.1 and TypeScript / Expo 58 / React Native 0.88 / React 19.3.0, as selected by [F13](../003-shared-quality/plan.md).

**Primary Dependencies**: Existing Spring Data JPA/Hibernate, TanStack Query and generated HTTP boundary. Query 5.104.3 is the inspected native-mechanism evidence, not permission for an implicit dependency upgrade.

**Storage**: PostgreSQL 18.6; account–team and account–pool associations. Mobile memory only.

**Testing**: JUnit, Spring MVC, Testcontainers PostgreSQL, Jest Expo and React Native Testing Library; existing documentation and OpenAPI checks.

**Target Platform**: Locally executed backend and native iOS/Android clients.

**Project Type**: Mobile application with a modular backend.

**Performance Goals**: No speculative throughput, load, capacity or monthly availability programme. Bounded ordinary reads and no N+1 traversal.

**Constraints**: Owner isolation, original account identities, current sporting visibility, no automatic replay, no club follow or seasonal transfer. Preserve F13 baseline/migration and privacy policies.

**Scale/Scope**: Team/pool follow state, alphabetical personal lists, shared seasonal selection, public counts and personal calendars. F07 notification delivery remains outside this plan.

## Constitution Check

The direction and final design are approved for [Home and Following](spec.md#design-evidence), including their shared season control, [sporting rows](../003-shared-quality/plan.md#constitution-check) and [calendar](../007-sporting-consultation/plan.md#constitution-check). [Earlier Follow and recovery checks](tasks.md#shared-account-and-sporting-composition) do not qualify the two destinations. [F05](../005-accounts-identity/spec.md#design-evidence) owns sign-in and Profile.

- F06 owns follows and personal selection; F02 owns sporting identities/visibility, F03 calendar semantics and F05 accounts/erasure. Consumer reconciliation is included below.
- The [shared design scope](../003-shared-quality/spec.md#evidence-scope) distinguishes visual approval from native and provider qualification.
- One canonical mobile OpenAPI source and the existing generation chain; no feature-local editable copy or new deployment.
- Ordinary relations, counts, projections and Query mechanisms satisfy the need without recovery infrastructure. The quickstart defines runtime validation scenarios.

## Project Structure

### Documentation (this feature)

```text
specs/009-following-personal-feed/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
└── contracts/README.md
```

### Source Code (repository root)

Integration locations:

```text
apps/backend/       # follow use cases, persistence projections and HTTP adapters
apps/mobile/        # shared follow controls, personal selection and Query consumers
contracts/http/     # canonical mobile routes and existing shared definitions
```

**Structure Decision**: Add cohesive F06 responsibilities inside F13's existing applications. Application ports return mapped values; persistence adapters may compose sporting and follow data without exposing managed entities. No feature-per-service split or generic feed engine.

## Persistence and concurrency

`FollowState` groups the coherent member read/replacement family behind the same persistence port. A member GET uses a short read-only repeatable-read transaction, checking original account existence and current F02 visibility without the account write lock. It may report the snapshot preceding a concurrent write or erasure. Replacements still take F05’s account lock before relation effects; erasure/write ordering, relation UUID/no-op semantics and `ReadFollowEligibility` remain unchanged. Each public operation owns its transaction; the private visibility step adds no transaction proxy.

Use two association tables with UUID identity, account/target foreign keys and uniqueness on each account–target pair. Deletion removes the relation; recreating it assigns a new identity. Hidden targets retain relationships. Account erasure removes all relations atomically, including hidden ones. See [data model](data-model.md).

The shared HTTP current-account resolver returns ordinary absence explicitly; following maps absent or different original identity to its opaque 404. Required-account consumers keep their own 403 behavior, and storage failure remains unavailable rather than absent.

Every write targets the authenticated owner's original usable account. Use F05's short account-row lock for follow writes and erasure; check sporting eligibility through F02-owned rules. Preserve the common lock order if an operation also requires sporting locks. No provider call or notification delivery occurs inside the transaction. A target that subsequently becomes hidden is filtered from reads without deleting the relation.

The operation replaces desired follow state: repeating true keeps the same relation; repeating false leaves it absent. Between devices, last server-recorded state wins, including delayed requests. No gesture timestamp, optimistic version conflict, tombstone or request ledger.

## Reads and boundaries

Season choices compose F02's `SportingSeasonSelection` scalar Criteria API with F06's own follow predicates in one native query. F02 alone supplies seasonal fields and current visible target selections; no sporting entity, repository or private HQL fragment crosses into F06. This preserves season order, closed-season consultation and the current-follow default without materializing target IDs. See the [common composition qualification](../003-shared-quality/quickstart.md#shared-backend-reads-images-and-authority).

The [canonical contracts](contracts/README.md) separate public counts from private state. Counts use the relationships directly, including retained hidden-target relations whenever the target itself is viewable. Failed reads never become zero. After final count-read failure, `FollowerCount` retains the icon and renders the static `Indisponible` label with `Nombre d’abonnés indisponible`; it derives this presentation from the existing public Query. There is no dedicated count Retry. A later ordinary successful read restores the number, without a second count state, polling or synchronization. Public requests and deliberate guest viewing require no private account read. F03's first signed-in Team/Pool composition additionally resolves the holder's Follow state under FR-029, without changing public endpoint admission or making count indispensable.
A public count NotFound keeps the count unavailable and invalidates only the addressed F03 detail
through its existing captured context, preserving that detail's current authority and private
contact withdrawal. It neither rewrites other sporting projections nor changes private Follow
state. The opaque private member NotFound cannot establish public sporting absence.

Personal lists compose one bounded target page directly from the selected rows and lookahead, twenty entries per page, effective public name in native French alphabetical order then UUID. Use PostgreSQL's deterministic `fr-x-icu` collation for the ordering expression through Hibernate's supported `collate`, not a stored normalized-name copy. Lists return current F03 summaries, omit hidden resources and have no business quota or total. The contract bounds page/nextPage to the native JPA offset range for twenty-item pages; reject unsupported traversal with BadRequest rather than overflowing or reporting a false end. Concurrent renames/hiding can shift offset pages until refresh; deduplicate displayed identities.

F02's `SportingTargetSelection` exposes only scalar identity, effective name, season and current
visibility expressions. F06 composes its own relations with those expressions and maps the bounded
selection through F03's existing batch summary API. A short read-only repeatable-read transaction
keeps selection and summaries consistent within one response; it creates no snapshot across pages.

Season options combine viewable catalog seasons and seasons of viewable follows, without hidden-only choices. Return the newest followed season as default, otherwise newest catalog season, otherwise omit the default. Keep a still-valid mobile selection; only a successful options read proves it unavailable. All seasons is represented by absent seasonId, not a fabricated sporting identity. A seasonal list/calendar NotFound retains ordinary error/retry and never triggers an options read. Opening the existing selector rereads options once. The existing choice owner applies its default or All seasons when successful options omit the selection, without cancelling or rewriting retained list/calendar queries. Failed/cancelled options prove no absence. No read callback/context, invalid-season registry, reciprocal query reset or automatic repair loop is added.

`ReadPersonalCalendar` couples the category-independent availability explanation with F03's `ReadMatchCalendar` in one short read-only repeatable-read transaction. F06's `JpaFollowReadStore` selects the original account's team and pool IDs in independent subqueries. Either participant or the pool can match those IDs. This gives PostgreSQL membership sets independent of the current match and preserves one row for overlapping follows. Apply the optional sporting season to the match's season. F03 exposes `CalendarWindow` and `ConsultationMatchSelection.Filter` over scalar identities and owns current visibility, category thresholds, selection of seven complete nonempty days, ordering, the exclusive continuation and detached summaries. F03 fetches the selected to-one presentation graph together and reuses it within that transaction, without per-match database queries, a materialized feed or a private sporting-port dependency.

F07 consumes the confirmed account union through an in-process read boundary. Its [producer owner](../011-notifications-delivery/plan.md#announcement-processing) holds the necessary sporting roots and any actor/attribution locks, then selects the audience once only for a newly allocated category. It neither locks audience accounts nor rereads the audience; later follows do not fail the producer or join that event. Existing account/inbox foreign keys and deletion cascades preserve integrity, including rollback on a required inbox insertion failure. Within each [push batch snapshot](../011-notifications-delivery/plan.md#expo-handoff-and-association-lifecycle), F06 returns the accounts following either current match team or the current pool in one union query. Both branches restrict the read to the supplied owners. A selected recipient who unfollows and re-follows can qualify without continuity of the previous relation UUID. A recipient with no current qualifying follow is excluded. The personal calendar's season selection supplies no delivery preference. [T044](tasks.md) validates these consumers through the [relationship scenarios](quickstart.md#relationships-and-calendar); F07 retains consumed facts, inbox/push lifecycle and cancellation. No follow event broker, outbox or notification implementation is introduced. F05 owns erasure and session isolation; F12 owns admission; F11's existing advertising triggers remain unchanged.

## Mobile state and failure handling

Use [F13 navigation and controls](../003-shared-quality/spec.md#functional-requirements) for two member destinations, each with a fixed header, two swipeable tabs and a season trigger. Home alone adds the [Notifications bell](../011-notifications-delivery/spec.md#functional-requirements), available through shared loading and failure. Remove Home branding and the Instagram shortcut. Keep each tab’s own list and scroll position within its valid context. Replace the paired disclosures with separate Teams and Pools lists.

Use [F03’s calendar presentation](../007-sporting-consultation/plan.md#calendar-presentation) for both Home tabs, previews and loading. Calendar groups and followed rows retain [F13’s first-content reveal](../003-shared-quality/plan.md#first-useful-composition).

Apply the [retained-collection decisions](research.md#retained-personal-collections). A public absence affects the projection being read. Omission from season options updates only the shared choice. Private refusal cancels affected reads and withdraws forbidden data.

Use [F05's Auth0-subject private React/Query lifetime](../005-accounts-identity/plan.md#mobile-session-and-shared-consumers) and the generated original-account/target keys. Derive matching account usability through F05's shared availability boundary: a technical reread failure alone does not erase an established UUID or confirmed Follow state. Detached mutation callbacks retain their captured client; no session epoch, registry or second private cache is introduced. F05's accepted same-subject quality-of-service limits remain applicable.

The Follow member GET and PUT, season options GET and follower count GET use the shared HTTP 401, 403 and 404 classification. F06 starts silent cancellation of the affected read's exact Query without reversion and publishes the refusal before awaiting cancellation. This prevents the older read from restoring forbidden data and leaves a new read free to publish its own result. A count 404 starts revalidation of the addressed sporting detail before the count withdrawal. Refused data returns only after a successful applicable read. The latest read error supplies current recovery feedback. [F13 withdrawal transition](../003-shared-quality/plan.md#frontend-server-read-conventions).

Personal Follow lists and the calendar apply the same HTTP classification within their original account and admission scope. A 401 or 403, or a 404 without an explicit season, cancels other affected reads and withdraws retained collection data. A 404 for an explicit season stays with that reader. The collection withdrawal preserves the failing reader's fetch status and error timestamp for Query to update when the attempt settles.

Team and Pool routes share one `useFollowStateQuery` with `SportingActions` and its query-free `FollowControl`. Only the private action uses an account/target key. The pager and audience stay mounted. On a signed-in page, failure of the required relationship read shows the F03 page Error card and retries that read. A failed public count independently shows `Indisponible` with its icon. See [shared Follow recovery](research.md#shared-sporting-follow-read-and-scoped-recovery).

Follow actions use [F13's ordinary native mutation conventions](../003-shared-quality/plan.md#frontend-mutation-conventions). Query owns shared confirmed member state. Each mounted native mutation owns pending/error presentation while the control retains its current confirmed label, selection and corresponding [F13 action variant](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). The confirmed response updates already admitted member data through `onSuccess` and `setQueryData`; it neither recreates unavailable entries nor clears a known access/visibility refusal, which requires a successful current member read. Ordinary failure retains the previous state and shared action feedback. Follow alone selects the shared Button's native `ActivityIndicator` option in its existing leading-icon slot; other buttons retain their existing loading presentation. This scoped native adaptation changes no layout or journey. A mutation key does not merge independent controls' pending state. Two visits/controls may send the same target desired-state requests; last server-recorded state wins. Keep F03's one shared team-follow action. Dependent read failures remain separate from the confirmed write. No mutation-cache guard, custom confirmation read or automatic replay is added.

After a confirmed change, reset affected personal list/calendar queries with native resetQueries, without old initialData/placeholderData. This cancels old traversal and reloads the first page of visible/enabled queries; inactive views load on next display. Query enablement follows the visible personal tab, rather than merely a mounted navigation screen. Set staleTime: Infinity for retained personal lists/calendars so re-enabling a populated query alone does not refetch it; keep F03's disabled mount/focus/reconnect refetches. Resets remove obsolete results. Explicit refreshes invoke the current observers even with infinite stale time. Preserve selected season/category, invalidate season options and the affected public count. No full-list optimistic rewrite or per-match origin metadata.

One `PersonalSeasonProvider` retains the selection for Home, Following and the contextual season sheet. The native principal and business account UUID scope that choice. Account replacement resets personal state, leaving public navigation intact. Opening either destination does not require the first account response. Options reads require [F05 account availability](../005-accounts-identity/plan.md#mobile-session-and-shared-consumers), F12 admission and an active personal destination or season sheet. An unrelated route or pending native departure suspends new reads. Pending departure closes the sheet. Cancellation restores access to the retained choice when admission permits it.

Use [F13’s intrinsic choice sheet](../003-shared-quality/plan.md#native-ui-and-approved-design) at `(ordinary)/(sheets)/season.tsx`. Share the plain season rows with Club and Search. Keep the personal choices and a single selection. Opening rereads options once. Failure hides choices behind Retry while Query retains the selection. Close on loss of admission. Preserve the origin for a confirmed [F10 report](../012-reports-feature-suggestions/contracts/README.md#mobile-entry-and-origin).

For [A30](spec.md#user-story-5--understand-counters-and-recover-after-an-error-priority-p1), keep [the pager](research.md#home-pager-during-common-read-failure) usable while account or season data is missing. `PageScrollView` and `ReadFeedback` keep recovery in the affected tab. Before a first usable account, show calendar placeholders on Home and row placeholders in Following. Tab changes do not restart a shared read. Only the initiating tab shows explicit Retry progress. Keep the card stable through repeated or suspended attempts and retain usable content during background reads. A first usable account may start on the destination’s default tab. A matching account keeps its tab and valid season.

Each list or calendar has its own read, retained position and continuation. A failed initial or full read uses [F13’s scoped Error card](../003-shared-quality/plan.md#native-ui-and-approved-design) in the affected tab. A next-page failure keeps the authorized rows, controls and position. The existing `ListContinuation` retries that cursor through `fetchNextPage({ cancelRefetch: false })` with the focus, authority, idle and remaining-page guards. Automatic paging pauses for that failure until explicit Retry. Other tabs remain usable.

Teams and Pools use [F03 sporting rows](../007-sporting-consultation/plan.md#sporting-list-rows), scoped UUID keys and the existing alphabetical order. Supply the returned season label only for All seasons. Each row opens the exact destination under F03 and F11. Follow actions stay on the destination. `NoAvailableFollows` supplies the common Search action for an empty list or a calendar with no available follows. A successful calendar with follows but no applicable matches keeps its distinct message.

A public count refusal cannot rewrite the personal lists, calendars or relationship. The addressed destination still withdraws restricted content on its own refusal.

Follow [F03’s shared refresh and grouping](../007-sporting-consultation/plan.md#mobile-state-and-navigation) for retained calendars and device-zone changes. Return to unchanged content preserves the reading position. Recomposition may move it. An uncertain Follow write keeps ordinary failure feedback and permits a later explicit retry without an extra confirmation step. A later read proves neither rollback nor cancellation of an earlier request.

## Qualification

Use the [quickstart](quickstart.md) to separate PostgreSQL ordering, generated consumers and native journeys. Reuse unchanged T029, T045, T054 and T056 evidence within its original scope. Integrate [shared sporting consumers](tasks.md#shared-sporting-consumers) before changing routes. [T064–T068](tasks.md#home-and-following-destinations) cover the updated screens through native return, recovery and account changes.

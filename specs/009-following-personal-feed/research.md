# Research: following and personal feed

The decisions below implement the accepted [F06 specification](spec.md) and the owner decisions recorded below. Documentation and inspected library code establish feasibility; they are not integrated application qualification.

## Follow mutation and personal traversal

**Decision**: Follow actions use the current [F13 mutation owner](../003-shared-quality/plan.md#frontend-mutation-conventions) within [F05's native principal/private-client lifetime](../005-accounts-identity/plan.md#mobile-session-and-shared-consumers). Confirmed desired-state writes reset affected personal lists/calendars through native `resetQueries`; failed or lost responses retain ordinary invalidation and later explicit retry without a successful-read prerequisite. No session generation, shared command guard or confirmation-read protocol is added.

Each mounted control owns its native mutation's pending state while retaining its confirmed label and selection; independent visits may send the same target concurrent desired-state requests. The confirmed response updates already admitted member data through native `onSuccess`/`setQueryData`, without restoring a known refusal; ordinary reads still refresh after settlement. This preserves F03's single team-follow action, database uniqueness/idempotence and last server-recorded state without a target-wide guard.

Selected-season NotFound uses ordinary error/retry without automatically rereading options. Opening the existing selector performs its ordinary options read; successful omission lets the choice owner select its valid default without changing other cached lists/calendars. Existing All-seasons and exact-season public projections wait for their own ordinary read. Failed options never establish absence. Native resets remain specific to confirmed writes: reciprocal resets after opaque refusals can re-enable sibling error observers and repeat requests.

**Rationale and evidence**: [QueryClient.resetQueries](https://tanstack.com/query/latest/docs/framework/react/reference/classes/QueryClient#resetqueries) resets cached traversal, cancels its pending reads and refetches active queries. Installed query-core 5.104.3 supplies this native implementation. Personal views derive `enabled` from actual visibility and retain `staleTime: Infinity`, so reset hidden views load their first page when displayed. No old `initialData` or `placeholderData` is supplied. The generated query prefixes cover both list kinds and all season/category/zone selections on the captured private client.

Ordinary calendar refresh keeps [F03's current native Query/grouping policy](../007-sporting-consultation/plan.md#mobile-state-and-navigation), including retained traversal refetch and separate loading-zone contexts. The confirmed-follow reset is a separate accepted interaction. The [validation scenarios](quickstart.md#integrated-personal-season-and-calendar) distinguish these paths using actual personal views and generated consumers.

**Alternatives**: Retaining old personal rows after a confirmed follow change can present the former selection after a failed reload. Copying per-match origins or building a synchronization/recovery store is unnecessary; the native reset preserves the component-owned season/category and leaves ordinary loading/error/retry to the existing views. Optimistic full-list/count rewrites and automatic mutation replay remain excluded.

## Shared sporting Follow read and scoped recovery

**Decision**: Share one route-owned relationship read between F03’s common-context boundary and F06’s control, using F05’s matching account availability. Key only the private action subtrees by account and target. Required-read presentation consumes [F13 FR-031/FR-036–FR-038](../003-shared-quality/spec.md#functional-requirements) at the scope defined by [F13 FR-041](../003-shared-quality/spec.md#first-useful-composition); preserve confirmation in Query independently of its current visible recovery state. A failed private relationship read takes the signed-in page scope; the existing common card relaunches that relationship read and masks its inverse action. Guests have no private prerequisite.

**Rationale**: Sharing the actual result through required `SportingActions.read` and query-free `FollowControl` avoids a second observer's unconditional opening refetch. The connected fallback has no product consumer; real composition tests exercise the route/control boundary rather than preserve a spare production API. [React identity](https://react.dev/learn/preserving-and-resetting-state) resets private command state when the account changes while preserving the public audience and pager.

**Alternatives**: Requiring the latest account read to succeed would hide an authorized confirmed result after a technical failure. Remounting the whole page discards independent scene state; a separate recovery store duplicates Query ownership.

## Relations, ordering and erasure

**Decision**: Persist ordinary unique account–target associations, lock the account during writes and erasure, and accept last server-recorded state between devices. A recreated follow has a new identity.

**Rationale and evidence**: [Spring Data JPA locking](https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html) and [PostgreSQL row locks](https://www.postgresql.org/docs/18/explicit-locking.html) support the existing F05 serialization mechanism. This protects transaction ordering and erasure, not global gesture chronology. Relation identity distinguishes follow lifecycles. F07 selects accounts once and checks their current qualifying follow before a prepared push, so re-following can qualify a selected account without reviving a skipped send or renewing an announcement allowance.

**Alternatives**: Client gesture ordering, stale-write conflicts, durable request ledgers and tombstones were rejected in favour of the owner-selected last-recorded rule. Existing invalidation and ordinary reads may observe current state after an ordinary failure; they are not a special verification protocol or a prerequisite to a later explicit desired-state command.

## Retained personal collections

**Decision**: Let each sporting projection refresh through its own ordinary read, destination opening or foreground refresh. Remove cross-projection public absence propagation without a synchronization replacement. Keep targeted withdrawal only for actual private refusal and account departure.

| Current observation                                                 | Owner and retained action                                                                                                                                                                                                                                                                                                                                                                                                           |
| ------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Private list/calendar 401/403; opaque 404                           | `following/api/personal-queries.ts` cancels older reads and withdraws forbidden collections in the captured account/admission context after an account refusal. A selected-season 404 uses the native Query error and existing card while retaining authorized cached data; it neither rewrites other seasons nor establishes private account refusal. Options refusals withdraw options without inventing an empty season catalog. |
| Public follower-count 404                                           | `following/api/use-follower-count-query.ts` keeps the count unavailable without rewriting retained lists/calendars or reconstructing private follow status. The destination retains current server authority and its existing private contact withdrawal.                                                                                                                                                                           |
| Successful options omission or calendar `hasAvailableFollows:false` | Options omission updates only the shared choice. A successful calendar response replaces only its own projection. Other retained exact-season/All-seasons pages remain until their ordinary reads; neither observation cancels or rewrites them.                                                                                                                                                                                    |
| Successful F03 link absence                                         | No F06 collection action; [F07 owns notification wording](../011-notifications-delivery/research.md#ordinary-mobile-read-state).                                                                                                                                                                                                                                                                                                    |
| Ordinary network/503 failure                                        | Keep still-authorized unchanged-context pages in Query for recovery. Their display and Retry follow [F13 FR-031/FR-036–FR-038](../003-shared-quality/spec.md#functional-requirements); failure proves neither disappearance nor zero follows/counts.                                                                                                                                                                                |

**Rationale**: FR-012/016 permit bounded staleness for already-loaded public sporting rows and cards. Immediate removal from every retained selection adds cache traversal, cancellation and status reconstruction without a user need. FR-015 retains valid journey context, while FR-023 and F05 still protect actual private authorization and original ownership. F03 owns the addressed destination and its server refusal; a retained result cannot grant access. Home's own reads establish current personal collection availability.

**Alternatives considered**: Collection-wide resets, a visibility registry, event subscriptions and mirrored status would preserve an unnecessary synchronization guarantee. Use existing reads and mutation-owned invalidation/reset instead. Actual private refusal remains different: invalidation alone can retain forbidden data after an outage, so its existing cancellation/removal and fresh-authorized-read restoration remain necessary.

**Verification**: Existing `personal-calendar`, `followed-lists`, `personal-season`, `follower-count` and `follow-recovery` suites distinguish retained public rows and cards, current destination refusal and ordinary refresh from private refusal followed by outage, original mutation ownership and independent admission/account contexts. [Native journeys](quickstart.md#mobile-journeys) exercise the actual composition proportionately; passing deterministic tests does not complete their native/provider owners.

## Lists, count and feed projections

**Decision**: Use Spring Data Slice for twenty-item alphabetical follow pages, direct relational counts and a sporting-calendar read selected by follow existence. Reuse F03's complete-day traversal rather than its public resource selector endpoint. Public-count final failure derives a static unavailable label from the existing Query and retains the icon; ordinary subsequent reads restore a number. No dedicated Retry, polling or count synchronization is necessary.

**Rationale and evidence**: [Spring Data query methods](https://docs.spring.io/spring-data/jpa/reference/repositories/query-methods-details.html) describe Slice's extra-row continuation without a total count. [Hibernate HQL](https://docs.hibernate.org/orm/7.4/querylanguage/html_single/) supports projections, existence predicates and collate. [PostgreSQL 18 collations](https://www.postgresql.org/docs/18/collation.html) document native fr-x-icu; the actual image must include ICU. Use the quoted native collation name through the supported HQL expression and test accented/homonymous names against that image.

**Alternatives**: Search-style opaque cursors, total counts, normalized-name copies, denormalized follower counters and materialized per-user feeds add machinery without an accepted need. Offset movement on concurrent changes is repaired by ordinary refresh; no snapshot guarantee or silent total cap is introduced. [JPA setFirstResult](<https://jakarta.ee/specifications/persistence/3.2/apidocs/jakarta.persistence/jakarta/persistence/Query.html#setFirstResult(int)>) accepts an int offset, as reflected by [Spring Data PageableUtils](https://docs.spring.io/spring-data/jpa/reference/api/java/org/springframework/data/jpa/support/PageableUtils.html). Bound page and nextPage to floor(Integer.MAX_VALUE / 20), or 107374182; unsupported traversal fails explicitly instead of overflowing or concealing further results. Public count stays independently readable without loading private state or the full sporting detail again.

F06 composes its own follows with F02's application-owned
[`SportingSeasonSelection`](../../apps/backend/src/main/java/com/blockout/backend/sporting/application/SportingSeasonSelection.java).
Only native scalar Criteria expressions and target subqueries cross that boundary; F02 keeps its
HQL and Criteria visibility definitions private. The result stays one database query without loading
all follow targets or exposing managed entities/repositories, and adds no query engine or cache.

## Contract and design scope

**Decision**: Extend the existing mobile root with relationship-state resources, private lists/options/calendar and public counts. Reuse F03 projections/parameters and F13 errors/generation. Keep F07 access in process.

**Rationale**: [HTTP PUT semantics](https://www.rfc-editor.org/rfc/rfc9110.html#name-put) permit replacement of the identified state; false is a valid representation without a persisted negative relation. This makes read/replace/idempotence explicit without a toggle command or additional removal protocol. The existing API is resource-oriented for generated clients, not a newly claimed hypermedia system.

Existing accepted Home/Sport journeys cover season changes, empty states, bounded reconciliation and ordinary errors. The shared compact button uses a loading capsule. The follow-specific native spinner and retained confirmed label/selection are a scoped control adaptation, leaving other buttons and the surrounding journey unchanged. Qualification remains described in [quickstart](quickstart.md), not claimed from the design or library documentation.

## Home pager during common-read failure

**Decision**: For [A30 and FR-029](spec.md#errors-concurrency-and-shared-responsibilities), retain the tabs while shared account or season data is unavailable. Existing `PagedTabs`, `PageScrollView` and `ReadFeedback` support a stable error card in each affected tab. [T056](tasks.md#shared-account-and-sporting-composition) covers this behavior within its original Home scope.

**Rationale**: Replacing the whole pager with one error card removes swipe navigation. Restarting account or season reads on each tab change duplicates work. The shared read supplies one result while only the initiating tab shows explicit Retry progress. Calendar and list requests wait for usable prerequisites. A list failure alone leaves the other tabs usable.

## Intrinsic personal-season presentation

**Decision**: Use the [shared intrinsic sheet](../003-shared-quality/research.md#account-readiness-basic-lists-and-intrinsic-sheets) and its plain, single-choice rows on `/season`. The ordinary Stack presents it above the calling tab. `PersonalSeasonProvider` at the common ancestor serves Home, Following and the sheet. Account, admission and focus guards suspend reads on unrelated destinations without dropping a valid choice.

**Rationale**: Native sizing and scrolling cover short and long option sets. A second selection store, route callbacks and per-device heights would duplicate the shared behavior. Check [presentation and return](quickstart.md#shared-personal-season-boundary) on both platforms.

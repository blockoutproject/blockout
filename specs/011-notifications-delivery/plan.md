# Implementation Plan: Notifications, inbox and push

**Spec**: [spec.md](spec.md)

**Input**: [spec.md](spec.md), [F06 follows](../009-following-personal-feed/plan.md), [F08 contributions](../010-live-contributions-moderation/plan.md) and [F12 admission](../013-administration-app-configuration/plan.md).

## Summary

Keep sporting announcement facts and personal inbox entries in the existing backend database, committed with the accepted business event. Derive current sporting presentation on reads. Send push through the Java SDK listed by Expo after commit, with ordinary in-memory processing and receipt checks, without a durable retry system. Use native mobile permissions and response events, explicitly suppressing foreground presentation through the SDK handler; refresh the private inbox on ordinary user/lifecycle occasions.

## Technical Context

**Language/Version**: Java 25 / Spring Boot 4.1.1; TypeScript / Expo SDK 58 / React Native 0.88 / React 19.3.0, under [F13](../003-shared-quality/plan.md).

**Primary Dependencies**: Existing Spring Data JPA/Hibernate, Spring scheduling/transaction events, Expo-listed Java SDK `io.github.hlspablo:expo-server-sdk-java:3.1.6` and Spring Boot’s native Apache HTTP builder, TanStack Query and F13 generated HTTP interfaces. The SDK-compatible `expo-notifications` package is installed; no copied provider protocol model or separate sending service. See [research](research.md#expo-delivery-through-the-existing-java-backend).

**Storage**: PostgreSQL 18.6; personal mobile cache and pending push/receipt work in memory. Installation UUID and connection-association identity are small device metadata, not a persisted inbox or cleanup credential.

**Testing**: JUnit/Spring MVC/Testcontainers PostgreSQL; Jest Expo/React Native Testing Library and physical-device qualification. Use the actual F13 repository verification targets; controlled transport and SQL tests do not establish physical receipt.

**Target Platform**: Locally executed backend; native iOS/Android builds and Expo Push with APNs/FCM.

**Project Type**: Mobile application with a modular backend.

**Performance Goals**: No speculative throughput/capacity programme or monthly availability commitment. Preserve domain timing and retention; respect documented provider request limits.

**Constraints**: Single durable inbox, current rights and visibility, no historical subscription snapshot, push replay, durable outbox, receipt journal, mobile polling or additional service. A provider acceptance is not receipt evidence.

**Scale/Scope**: Four sporting announcement families, account-owned inbox and installation associations. No campaigns, moderation alerts, new notification preferences or silent synchronization.

## Constitution Check

The approved direction and final design cover entry from Home, receipt periods, the team names and receipt label, and one Match action per entry. [T142–T145](tasks.md#notifications-from-home) cover the revised inbox. Native navigation remains to be verified. Push delivery retains its own qualification.

| Principle         | Application                                                                                                                                                                                                                                                                               |
| ----------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| I — Specification | Accepted changes are integrated into the current F07 requirements, including actual trigger-time audience, ordinary refresh and a common 29-day consultation cutoff.                                                                                                                      |
| II — Ownership    | Sporting facts remain F02/F03/F08, follows F06, accounts F05, access F12 and privacy/transition F11/F14. F07 owns announcements, inbox and destinations.                                                                                                                                  |
| III — Design      | The [notification requirements](spec.md) define the approved behavior. Qualify native push separately.                                                                                                                                                                                    |
| IV — Contracts    | Extend the canonical mobile root; keep the F13 dialect and generation chain. The quickstart guides generated-consumer and integration validation.                                                                                                                                         |
| V — Simplicity    | Native Spring scheduling/transactions and the Expo-listed Java SDK; native Expo presentation and receipts. No delivery ledger, broker, retry engine or mobile polling.                                                                                                                    |
| Prerequisites     | The accepted [F06](../009-following-personal-feed/plan.md), [F08](../010-live-contributions-moderation/plan.md) and [F12](../013-administration-app-configuration/plan.md) plans supply follows, contributions and admission boundaries; runtime/provider qualification remains separate. |

## Project Structure

### Documentation (this feature)

```text
specs/011-notifications-delivery/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/README.md
└── quickstart.md
```

### Source code

```text
apps/backend/   # notifications application boundary, persistence and Expo adapter
apps/mobile/    # inbox queries, native notification lifecycle and match navigation
contracts/http/mobile/notifications/
├── paths.yaml
├── parameters.yaml
└── schemas.yaml
```

Use feature-owned application services and persistence ports inside the existing applications. Generated DTOs stay at HTTP boundaries and generated output remains outside Git. No new deployable or collector endpoint is needed.

## Announcement processing

[F02](../002-sporting-data/plan.md#results-and-dependent-transitions) supplies the previous and accepted results when either is final, plus discovery and reconstruction context. F08 reports accepted publications. Only a new announcement triggers `AllocateAnnouncements`, which takes the locked match, family and processing instant. F06's `recipientsForMatch` selects followers of either team or the pool in one union, independent of the displayed season.

F07 assigns one UUID per [personal entry](data-model.md#personal-notification). For multiple recipients, `JpaNotificationStore` batches up to 100 inserts on the producer's Hibernate session. The normal flush enforces uniqueness and foreign keys.

Lock sporting roots in [F02 order](../002-sporting-data/plan.md#acceptance-and-concurrency), then any actor and attribution accounts needed for authorization, erasure or quota in UUID order. Result acceptance and publication share the match lock. Select once without locking recipient accounts. Later follows cannot join or abort the event. Account erasure cascades to the inbox. A required write failure, including a concurrent erasure that prevents insertion, rolls back only this match and its entries.

For an eligible result, read the current public F08 link under the match lock to fix the composition once (FR-007). Record the [match announcement facts](data-model.md#match-announcement-facts) even without recipients. Record final results silently on first discovery, initial import or reconstruction (FR-003).

After activating a version and advancing its revision, F08 calls `ProcessLinkAnnouncement.processAcceptedPublication` under the same locks. The write establishes link presence. At F08's processing instant, a publication can consume the live category from the reliable start until finality, or the post-result-link category after finality.

Each minute, sample one cutoff for the pass. Select active F08 links in ascending match UUID pages of 100, continuing strictly after the last visited ID. Apply the [F03 match selection](contracts/README.md#in-process-interfaces) and exclude matches with a processed live or replay announcement before limiting each page. [F08](../010-live-contributions-moderation/plan.md#interfaces-and-compatibility) returns only publishable match IDs for processing, along with the cursor of the original page. An entire page of unusable links therefore starts no match transactions and cannot hide later candidates.

Process each candidate in its own transaction. Lock the season, current division when classified and match in F02 order. Recheck visibility and FR-005 at the current processing instant before confirming the link is still active. Only then select followers for a live announcement. A failed candidate can qualify on a later pass without a per-match timer or historical audience.

## Inbox, retention and mobile state

Open Notifications from the Home bell in [F13’s shared navigation](../003-shared-quality/plan.md#shared-page-composition). Reuse its header with one Back action through account recovery and all inbox states. Keep [F13’s content reveal](../003-shared-quality/plan.md#first-useful-composition) and [F10’s screen-report origin](../012-reports-feature-suggestions/plan.md#access-and-presentation).

Derive [receipt periods](spec.md#functional-requirements) from the visible ordered entries after age filtering. Use the local calendar day of `createdAt`, independent of the match date and elapsed expiry. Render a heading only at a change of period, including the first row. Keep notification IDs as list keys. Recompute on ordinary reads and returns without a timer or another cache.

Use one accessible Match link per row. Share F03’s team logos and score presentation using the supplied division color. Keep the team names and left-aligned receipt label together, vertically centered beside the result or video label. Use the same layout for loading. Remove nested links and pool decoration. The [mobile read-state decision](research.md#ordinary-mobile-read-state) keeps public sporting data until the next ordinary inbox read. Opening Match checks current access.

Read current sporting data through owner-controlled projections, rather than copying score/name/link text into every personal row. The family, original time and read state stay stable. An ordinary read after a withdrawn result or missing stream link updates the wording and preserves the notification identity. Stream links open through the ordinary Match page. The whole entry opens Match independently of read acknowledgment. Request the mutation only for an unread entry belonging to the current account. Page and projection reads use one short read-only repeatable-read transaction when several queries are needed, avoiding internally mixed representations without a cross-request snapshot.

Use the [fixed F07 wording](spec.md#sporting-notification-wording) at the existing render boundaries. Push preparation reads both team names and, for result families, the official final score from the current admitted entry. It keeps the title and template of the family selected at allocation. The HTTP `title` carries only the authorized inbox video wording and raw official special score. It is empty when neither applies. The next ordinary refresh uses the same projection for retained entries. Keep the existing API shape and provider payload fields. The persistence adapter writes `FIRST` to the existing `variant` column, which current rendering ignores. Existing rows remain valid without a migration.

For a read acknowledgement, locate the match by owner and entry ID. Take shared locks on the season, current division, pool and match in that order, then lock the original account. Recheck ownership, age and visibility before returning the current entry. Refuse unavailable entries and update only unread ones.

Use Spring Data keyset scrolling with current authorization/visibility criteria, sorting by non-null `createdAt DESC, id DESC`, twenty rows per page. Encode only those continuation keys in an opaque URL-safe cursor; reject malformed values as BadRequest. No persisted cursor, signing service or lookup of a deleted anchor is required. The supplying account and current access predicates always apply. Refresh restarts from newest entries; no historical snapshot or full-inbox download.

All server reads/sends exclude entries aged at least 29 elapsed days. The daily purge deletes such rows across all accounts/families/read/visibility states, normally before 30 days. Use one bulk age-cutoff deletion in one explicit transaction. Refuse an ambient transaction at this scheduler-owned boundary, so completion and the affected count are published only after the single transaction actually commits. A definite transaction refusal rolls back the whole pass; a lost commit acknowledgement leaves completion unconfirmed even if the whole pass committed. There is no partial-progress protocol and no deletion count is claimed without confirmation; earlier completed passes remain committed. Failure is observable under F13 and the next daily pass tries again; persistent failures use manual intervention. The larger single lock/WAL/rollback unit is an accepted limit, with no deletion-volume or incremental-progress commitment. In F05's local transaction, existing account foreign keys cascade the account delete to inbox entries and push destinations. Non-personal match facts survive personal purge. F11/F13 obligations apply before reopening restored data.

Filter retained loaded entries by their original creation time at ordinary inbox reads, opening and foreground return, including offline. Opening/resume filters before display. An unchanged active page may retain its previous projection until the next ordinary event; no exact-expiry timeout, polling or replacement scheduler is used. There is no unread aggregate, earliest-expiry projection or summary endpoint. The keyset and creation-time indexes support these reads; the schema has no unread aggregate index.

TanStack Query owns server-confirmed data through generated owner/page keys in F05's current private client. Inbox reads and matching-owner acknowledgements combine [F05 account availability](../005-accounts-identity/plan.md#mobile-session-and-shared-consumers) with ordinary F12 admission. The focused, admitted inbox has an enabled native observer, so mutation-option invalidation can refetch it; inactive views use ordinary next-focus recovery. Opening, foreground return, explicit refresh and foreground push supply ordinary refresh occasions. Passive foreground return and push receipt share the same retained-inbox read. It applies the age cutoff before refetch, with the latest outcome recorded by Query. A direct read mutation inherits the existing F13 QueryClient policy, sends only true, then invalidates the inbox without a read-true overlay or a lost-response member-read protocol. A temporary stale read flag and multi-page native refetch cost are accepted; persisted server read state still changes only false → true. Different principals get different private clients; detached callbacks keep their original one.

Inbox withdrawal uses the exact owner Query key captured in the inbox options. On a list GET 401, 403 or 404, the reader withdraws that Query and throws the current error. On an external PATCH 401 or 403, the command starts cancellation before withdrawing the same Query. A notification PATCH 404 cancels the pending list read and removes only the addressed notification from retained pages. Ordinary mutation settlement still invalidates the inbox. Restoring withdrawn data requires a fresh authorized list read and remains subject to ordinary-event age filtering. [F13 refusal classification and withdrawal](../003-shared-quality/plan.md#frontend-server-read-conventions).

Follow [F13 recovery](../003-shared-quality/plan.md#repeated-interaction-conventions) for the account and inbox. Keep `ReadFeedback` and the scoped card stable during explicit Retry. Retain the native refresh control to preserve Android’s scroll reference and edge, disabling its gesture when no content is loaded. On next-page failure keep the authorized list mounted, even if expiry hides every row. Only explicit `ListContinuation` Retry resumes that cursor through `fetchNextPage({ cancelRefetch: false })` with existing readiness guards. Keep the shared bottom clearance.

Register `setNotificationHandler` with `shouldShowBanner`, `shouldShowList`, `shouldPlaySound` and `shouldSetBadge` all false: Expo SDK 58 presents foreground notifications by default, while the accepted product behavior requires silence. Add no replacement banner, sound or local notification. The ordinary receive listener requests inbox refresh, whose final required-read failure follows [F13 FR-031/FR-036–FR-038](../003-shared-quality/spec.md#functional-requirements) without new notification presentation; receipt and presentation are separate SDK capabilities. Keep `badge` absent from outgoing Expo messages. Use only the standard nonblocking `setBadgeCountAsync(0)` at the native lifecycle owner to clear a previous app-controlled value, without account-count state or a migration flag. Launcher-owned indicators and already presented notifications remain platform-controlled. No replacement indicator or badge synchronization is added.

A push contains notification, owner-account and match identities plus safe sporting text. It is not authorization. Use Expo's ordinary initial-response and tap APIs to route once through the existing match navigator when public admission, resolved SDK identity and native navigation permit it, clearing the handled native response through the SDK. Neither root enablement nor NotificationLifecycle’s internal readiness waits for the first account GET or business UUID. Attempt read acknowledgement only with an already usable matching current account; missing prerequisites neither delay public Match routing nor invent an acknowledgement or deferred tap/read queue. Registration still waits for its actual matching business-account prerequisites. Purged entries are not recreated. Under another account or guest access, open only the match with current rights, without an old-inbox request. Navigation/read failures remain ordinary and independent: failed navigation does not undo an accepted mark; mark failure uses action feedback only while the original inbox account is current and never becomes a Match-page read error. System notification taps navigate directly outside [F11's advertising counter](../004-advertising-privacy-legal/spec.md#advertising-actions-and-frequency).

## Expo handoff and association lifecycle

For a nonempty audience, `AfterCommitAnnouncements` publishes one immutable event in the producer transaction. It includes every selected account, even those without a destination. When push is enabled, one query captures their association IDs, revisions and addresses. Disabling push skips that query and leaves the destination map empty.

After commit, `DeliverPush` submits ordered batches of up to 100 destinations for one event. For each batch, `ReadPushEligibility` opens one short read-only repeatable-read transaction. Join retained entries and subscriptions by owner, restricting the read to captured IDs, the original match and family, and F03 visibility. Compare each entry, owner, device row, revision and address together. Read the match once, check F06 follows for the remaining owners and render the original family once. Return results in capture order. After the transaction closes, check F12 immediately before each nonempty handoff. Maintenance blocks new sends, including for operators, but cannot recall a push already in transit.

The [bounded sender construction](research.md#bounded-sender-construction) defines executor, pacing and receipt-memory bounds; the environment permits one enabled sender per project. The Expo adapter uses the listed Java SDK with bounded native HTTP waits and automatic retries disabled. Follow native limits: at most 100 messages per request in one project, 600 messages/second/project and 4 KiB per payload. Dispatch through a bounded ordinary executor/paced batches; an overloaded or stopped process can drop unsent work with a safe diagnostic. Do not add a durable queue or automatic resend after refusal, timeout or uncertain response. Expo enforces the payload limit through ordinary SDK/provider outcomes, without local duplicate serialization or a custom HTTP refusal interceptor. A parsed refusal of the send establishes rejection. An empty or unreadable error response can leave the outcome unknown. These limits are provider constraints, not a Blockout capacity target.

Group [push diagnostics](contracts/README.md#push-diagnostics) within each batch. Share the preparation snapshot with the sender. Retain the match context and submission time with the original association and ticket only in memory for receipt correlation. An ordinary scheduled callback checks receipts once around fifteen minutes later, grouping up to 1,000 IDs per request. Missing/failed checks or a restart lose the evidence without resending. Process per-ticket errors and only invalidate the still-matching association/revision for `DeviceNotRegistered`. A late receipt cannot remove a newer registration. No SQL transaction spans either provider call.

Use one random UUID per installation, not the OS version or Expo address. Create a fresh subscription UUID per sign-in, including A → guest → A. Keep it for token rotation; authenticated PUT completely replaces its address and installation association. Uniqueness permits only one current association per installation/address. Serialize competing affected-account updates in existing account-lock order and enforce uniqueness in PostgreSQL. An ordinary concurrent uniqueness failure rolls back and returns Conflict; reconcile on the next normal registration occasion. Last accepted registration wins; this is not a new server session registry or a promise of global client-time ordering. DELETE targets only the exact owner/subscription UUID. Native JPA versioning guards delayed provider invalidation; explicitly increment the version on a successful re-registration even when its address is unchanged.

Capture the principal and account UUID before registration. At sign-in and foreground return, read the native token with `getDevicePushTokenAsync()`. A listener event supplies its token directly, even if a pending read later fails. Use `getExpoPushTokenAsync({ projectId, devicePushToken })` to obtain the address for the PUT. When the listener reports the same token during registration, reuse the conversion and PUT for that sign-in and project. A later foreground return registers again even if the address is unchanged.

Cancel obsolete work on rotation or account change. An already transmitted PUT can still arrive last and replace the current association until the next successful registration under [FR-030](spec.md#functional-requirements).

For ordinary departure, keep dispatch evidence in the current in-memory association when the generated PUT reaches the transport send. Abandon preparation locally if it stopped before dispatch. After dispatch, attempt one bounded DELETE for the exact old association before discarding its credentials, including when the PUT outcome is uncertain. On acknowledged account erasure, abandon the old association locally under F05. No account-specific badge bookkeeping remains; the native lifecycle’s standard best-effort zero clear handles values left by an earlier app version without delaying session use. Leave already presented system notifications to platform behavior, including after an ordinary app opening; do not enumerate, dismiss or reconcile them with the inbox. They may remain, and no recall or cleanup retry is promised. Clear a handled tap response only as part of ordinary navigation, not as a notification-center cleanup operation. Other installations remain. Previously handed-off or unsuccessfully detached pushes may still arrive under the accepted F05 limitation. Account erasure removes all destination rows transactionally.

Keep provider credentials private. Diagnostics record safe outcomes and counts without exposing addresses, credentials or notification content. Provider delivery may be delayed. The push describes the event that triggered the attempt, and Match opening applies current video authority.

## Interfaces and compatibility

The [contract guide](contracts/README.md) identifies canonical resources, owner boundaries and generated consumers. Use named shared Problem Details, private `no-store`, strict request properties and additive response properties. Read intent accepts only true. Registration returns 201 with Location for creation, 200 for replacement; removal returns 204 without content, including an already absent association. No asynchronous job resource or 202.

F02/F08 share transaction semantics; F06 supplies the selected account union and current follow eligibility without a history table; F05 supplies original account identity and local erasure; F12 owns admission/maintenance; F11 owns privacy and existing ads; F14 owns the reset without notification import or replay. Their targeted cross-references point here instead of duplicating delivery design. The API keeps F13's admitted-client compatibility, generators and response validation, without an inbox-summary operation. It does not claim full hypermedia REST conformance or introduce a hypermedia framework.

## Design and qualification

Check [inbox presentation and traversal](quickstart.md#sporting-copy) with controlled local dates and the existing account and authorization tests. Verify the [native journey](quickstart.md#essential-scenarios) including return to the same Home context. Earlier T060 and T081 evidence covers only unchanged behavior. T046 retains sporting visibility checks. T040 and T041 retain separate producer and physical provider scopes. This presentation change needs no new service, storage or delivery mechanism.

# Research: In-app announcements

## Startup and voluntary reading

**Decision**: Start the current-publication read as soon as ordinary admission allows, in parallel with remaining startup work. On initial guest continuation, start a fresh read alongside credential clearing. Ignore any earlier pre-choice result for automatic display. Read the installation marker independently. Keep the one launch decision above account remounts in the [root layout](../../apps/mobile/src/app/_layout.tsx). Decide at the first focused Home entry for a member or Search entry after initial guest continuation. Only fresh, still-active content and a resolved marker can qualify. Text and media descriptors suffice even while image bytes load.

**Rationale**: The [initial route](../../apps/mobile/src/app/index.tsx) can take a guest through the sign-in screen before Search. Preserve that choice, but give discovery, actual authentication, restrictions, a direct route, a [pending notification](../../apps/mobile/src/features/notifications/native/notification-lifecycle.tsx), another presentation or interaction and leaving the foreground priority. An excluded launch or unresolved prerequisite at entry consumes the opportunity for this run. When a launch read finishes late, update the badge even without another gesture. Never open the card automatically after entry.

**Alternatives considered**: Adding the payload to the access check would couple optional content to mandatory admission. Waiting for media would delay the destination. A periodic fetch or a foreground-triggered presentation would interrupt an existing journey.

## Presentation and recovery

**Decision**: Share a centered reader with preview. Show the fixed badge only for an active announcement in the member’s Home header or the guest’s Search header. Preserve the existing support entry. Reuse the initial read, refresh on return to that destination or foreground there, and check again on a tap. Do not retain the last successful content as the result of a failed check. A confirmed absence removes the badge. A failed voluntary read allows retry without leaving the destination.

**Rationale**: After a successful empty read, a newly published announcement appears at the next ordinary read. An open card keeps its ordered content, original link and publication ID until dismissal. [Native visibility](https://reactnative.dev/docs/0.88/modal#onshow) commits one public opening. Connect the automatic case to the existing [interstitial lifecycle](../../apps/mobile/src/features/advertising/interstitial-lifecycle.ts) once. A preview never enters this path. If native consent presentation has begun, skip automatic display for the run. If the card is already presented, defer the [native consent form](../../apps/mobile/src/features/advertising/advertising-privacy.ts) until dismissal and recheck eligibility. Keep the consent information refresh independent.

Use [native handoff](../../apps/mobile/src/shared/native/use-native-handoff.ts) with [Linking.openURL](https://reactnative.dev/docs/0.88/linking#openurl) so the OS selects an app or browser. Preserve retry and dismissal on failure. Pass the original public ID to F10 when reporting.

**Alternatives considered**: Recording on request or mount consumes failed presentations. A separate reader for preview could drift from public rendering. A browser embedded in Blockout or per-site detection would override the native link choice.

## One operator workflow

**Decision**: Open Annonces directly from Profile. Show current content and totals, upcoming dates, one create or resume action and a separate history list. Use one [F13 form](../003-shared-quality/plan.md#frontend-form-conventions) for the draft, a scheduled message or a live correction. Keep the mounted editor, prepared files and list position through preview and recoverable errors. Use the same reader with the fixed audience, entered dates and action visible. Keep external effects disabled in preview. Preserve the ordinary dirty-exit confirmation and disable duplicate submission while a write is pending. Publishing and scheduling submit the exact values confirmed in the editor.

**Rationale**: Saving a draft explicitly replaces the whole shared draft. The last successful save wins. An operator can schedule several messages without keeping several unfinished drafts. A separate safe read resolves uncertainty without repeating a change. Revocation or account replacement withdraws private data, including previews.

**Alternatives considered**: Draft checkouts, collaborative editing, version dialogs and an automatic resend queue add work for operators without improving the confirmed-content guarantee.

## Calendar and results

**Decision**: Derive availability on the server from actual start and exclusive end. Use [Java 25 local day boundaries](<https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html#atStartOfDay(java.time.ZoneId)>) in Europe/Paris. Serialize editorial changes on the permanent draft row with a [PostgreSQL row lock](https://www.postgresql.org/docs/18/explicit-locking.html#LOCKING-ROWS). Increment one publication total atomically for each received event.

**Rationale**: Calendar validation must also work when there are no scheduled rows to lock. The transaction protects the schedule without locking anyone's editor. Paris days can span 23 or 25 hours. Delayed presses from an open card still belong to its original publication. Aggregate counts may miss failed deliveries and cannot establish unique reach.

**Alternatives considered**: A midnight job adds failure and catch-up cases. Adding 24 hours mishandles daylight saving. A durable event log or identity-based deduplication retains information the operator does not need.

## Media

**Decision**: Reuse the [support image preparation](../../apps/mobile/src/features/support/model/support-images.ts) and its repeated-file envelope. Share only the concrete preparation and multipart functions, keeping the two forms and storage policies separate. Use [Expo selection](https://docs.expo.dev/versions/v58.0.0/sdk/imagepicker/) without square editing, native orientation and proportional preparation within 2560 by 2560. Send new files alongside JSON in one [Spring MVC multipart request](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-methods/multipart-forms.html). Reorder retained images by ID. Use the existing [private image lifecycle](../../apps/backend/src/main/java/com/blockout/backend/shared/image/ImageObjects.java).

**Rationale**: Five 5 MiB files fit the existing 26 MiB multipart limit with room for metadata and framing. First-image dimensions keep the frame stable on download failure. Keep all final images privately after expiry, withdrawal or replacement, up to 25 MiB per publication. Fetch only covers for history. Set [Expo Image cachePolicy](https://docs.expo.dev/versions/v58.0.0/sdk/image/#cachepolicy) to `none` because its default disk cache can bypass subsequent access checks.

**Alternatives considered**: Keeping only the cover loses the other final images. A separate staging API adds orphan handling. Re-uploading unchanged files wastes bandwidth. Public object URLs prevent immediate control of subsequent reads.

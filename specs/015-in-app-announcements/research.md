# Research: In-app announcements

## Startup and voluntary reading

**Decision**: Keep one reader above ordinary navigation. Check the current publication at startup, on ordinary returns under [FR-013](spec.md#functional-requirements) and on foreground return from any ordinary screen. Read the [installation marker](data-model.md#reading-and-results) independently. Present a fresh eligible result as soon as both are available, even after a touch or route change. Never wait for images or hold navigation.

**Rationale**: The [initial route](../../apps/mobile/src/app/index.tsx) can take a guest through sign-in to Search faster than the network can respond. Screen focus is an unreliable deadline. Defer presentation while the app is in the background, ordinary access is blocked, discovery or sign-in is in progress, or another native presentation is visible. Resume with the latest active result over the current destination.

**Alternatives considered**: Adding the payload to the access check would couple optional content to mandatory admission. A timer would still miss slow responses. Existing checks cover new publications without polling or push.

## Presentation and recovery

**Decision**: Share a centered reader with preview. Give each image its own frame with the first image’s proportions and keep the full image visible. Fit the navigation arrows beside the title or on their own row. Respect reduced motion when animating the arrows and dismissing the card. Reuse the ordinary check for the [FR-013 shortcut](spec.md#functional-requirements) on Home and guest Search. After dismissal the form uses the screen’s ordinary context without any announcement details. Keep the known shortcut in the header across focus changes. Share a pending check and reuse successful checks, including absence, for up to one minute on navigation. Expiry and successful publication changes on this device override that window. Recheck on foreground return and on each tap, superseding older requests. A tap opens the fresh result voluntarily. If it finds a new publication, the next ordinary check can still show it automatically. Leaving the screen cancels only the voluntary opening. A newly discovered publication remains eligible on the current screen. A background failure leaves the host usable. A failed tap uses ordinary action feedback and allows another tap. Only open a fresh active result. Confirmed absence removes the shortcut.

**Rationale**: An open card keeps its ordered content, original link and publication ID until dismissal. [Native visibility](https://reactnative.dev/docs/0.88/modal#onshow) commits one public opening. Only automatic display updates the installation marker and starts the [interstitial interval](../../apps/mobile/src/features/advertising/interstitial-lifecycle.ts). Preview never enters this path. Give the startup check and reader priority over optional prompts, including the [consent form](../../apps/mobile/src/features/advertising/advertising-privacy.ts). Recheck prompt eligibility after dismissal or if no announcement opens. Keep consent information refresh independent.

Give horizontal swipes over gallery images priority over card dismissal and let readers scroll long content. A swipe of the card in any direction, the close control, an outside tap and system back all dismiss without a click. The same applies to the common button when there is no link.

For a link, use [native handoff](../../apps/mobile/src/shared/native/use-native-handoff.ts) with [Linking.openURL](https://reactnative.dev/docs/0.88/linking#openurl) so the OS selects an app or browser. Scope shared action feedback inside the modal as in the [versions preview](../../apps/mobile/src/features/access/forms/application-versions-form.tsx). Show an opening error on the card and keep retry and dismissal available.

**Alternatives considered**: Recording on request or mount consumes failed presentations. A separate reader for preview could drift from public rendering. A browser embedded in Blockout or per-site detection would override the native link choice.

## One operator workflow

**Decision**: Open Annonces directly from Profile. Show current content and totals, upcoming dates, one create or resume action and a separate history list. Use one [F13 form](../003-shared-quality/plan.md#frontend-form-conventions) for the draft, a scheduled message or a live correction. Preserve the editor and list position through preview. Keep the audience and dates in the editor. Preview shows the public card with an inert button at normal contrast. Resolve the displayed label in one place for preview and reading. Keep the editable label empty until the operator supplies one. Persisting a default would make it indistinguishable from an explicit choice after a link change. Keep the ordinary dirty-exit confirmation and prevent duplicate submission while pending. Submit exactly what the operator confirmed.

**Rationale**: The last successful save replaces the shared draft. Apply [ordinary mutation handling](../003-shared-quality/plan.md#frontend-mutation-conventions) and invalidate affected reads. On failure or lost acknowledgement, keep input and prepared files, show the usual error once and permit manual resubmission without a prior read. Use [native pull-to-refresh and scoped read feedback](../003-shared-quality/plan.md#repeated-interaction-conventions) on eligible loaded administrative views. Refresh shows current state only. Its failure cannot reverse an acknowledged change. Withdraw private data, including previews, on access refusal or account replacement.

**Alternatives considered**: Draft checkouts, collaborative editing, version dialogs and an automatic resend queue add work for operators without improving the confirmed-content guarantee.

## Calendar and results

**Decision**: Derive availability on the server from actual start and exclusive end. Truncate the clock to PostgreSQL microseconds for editorial decisions, reads and event counts so that rounding cannot move an observation into the next period. Use [Java 25 local day boundaries](<https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html#atStartOfDay(java.time.ZoneId)>) in Europe/Paris. Serialize editorial changes on the permanent draft row with a [PostgreSQL row lock](https://www.postgresql.org/docs/18/explicit-locking.html#LOCKING-ROWS). Increment one publication total atomically for each received event.

**Rationale**: Calendar validation must also work when there are no scheduled rows to lock. The transaction protects the schedule without locking anyone's editor. Paris days can span 23 or 25 hours. Delayed presses from an open card still belong to its original publication. Aggregate counts may miss failed deliveries and cannot establish unique reach.

**Alternatives considered**: A midnight job adds failure and catch-up cases. Adding 24 hours mishandles daylight saving. A durable event log or identity-based deduplication retains information the operator does not need.

## Media

**Decision**: Reuse the [support image preparation](../../apps/mobile/src/features/support/model/support-images.ts) and its repeated-file envelope. Share only the concrete preparation and multipart functions, keeping the two forms and storage policies separate. Use [Expo selection](https://docs.expo.dev/versions/v58.0.0/sdk/imagepicker/) without square editing, native orientation and proportional preparation within 2560 by 2560. Send new files alongside JSON in one [Spring MVC multipart request](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-methods/multipart-forms.html). Reorder retained images by ID. Use the existing [private image lifecycle](../../apps/backend/src/main/java/com/blockout/backend/shared/image/ImageObjects.java).

**Rationale**: Five 5 MiB files fit the existing 26 MiB multipart limit with room for metadata and framing. First-image dimensions keep the frame stable on download failure. Keep all final images privately after expiry, withdrawal or replacement, up to 25 MiB per publication. Fetch only covers for history. Set [Expo Image cachePolicy](https://docs.expo.dev/versions/v58.0.0/sdk/image/#cachepolicy) to `memory` for public images and `none` for private or bypass reads. The default disk cache could bypass later access checks. Use [TanStack Query](https://tanstack.com/query/latest/docs/framework/react/guides/prefetching) to prepare only the active public cover without delaying entry. Match the backend path, publication, immutable image ID and access scope for both preparation and display. Reuse public image data in memory until normal inactive collection. Private previews and maintenance bypass reads do not share that cache.

**Alternatives considered**: Keeping only the cover loses the other final images. A separate staging API adds orphan handling. Re-uploading unchanged files wastes bandwidth. Public object URLs prevent immediate control of subsequent reads.

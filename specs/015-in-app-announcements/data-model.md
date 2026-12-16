# Data model: In-app announcements

## Editorial content

One permanent draft and each confirmed announcement own the same content structure. Store the shared fields once and order images by position within their owner.

| Record         | Data                                                                                          | Invariants                                                                                                                                                                                              |
| -------------- | --------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Draft`        | `message`, `startDate`, `endDate`                                                             | One shared slot. Each field is optional. An empty slot differs from a saved incomplete message. A successful save replaces the whole draft.                                                             |
| `Announcement` | `id`, `message`, `startsAt`, `endsAt`, `automaticDisplays`, `voluntaryOpenings`, `linkClicks` | One confirmed message and one period per public UUID. Start and exclusive end are instants. The three nonnegative totals start at zero. Corrections preserve identity, original start and totals.       |
| `Message`      | `wordingMode`, `title`, `text`, `sponsorName`, `url`, `actionLabel`, `images`                 | Shared or per-image wording. A nonblank sponsor name identifies the whole message. The sponsor and common link are optional. No configurable audience or sponsorship flag.                              |
| `OrderedImage` | `id`, `position`, `objectKey`, `mediaType`, `width`, `height`, `title`, `text`                | Up to five images per message. Each has one owner, an opaque UUID, a unique position within its message, a private key, detected type and oriented dimensions. Individual wording moves with the image. |

A draft can retain unfinished fields and images without wording. File admission and ownership checks always apply. On publication, scheduling or correction require a nonblank `Message.title` for shared wording, including a message without images. Per-image wording requires at least one image and a nonblank `OrderedImage.title` on each. Both `text` fields are optional supporting text. Use the shared title or the first ordered image’s title for schedule and history labels.

One button applies to the whole message. Accept an optional complete HTTP or HTTPS link with a host without contacting the destination. Preserve a nonblank `actionLabel` with or without a link, even when it matches the displayed default. Store missing or blank labels as absent in drafts and publications. The client resolves the defaults in [FR-004](spec.md#functional-requirements) from the current link. Changing or removing a link never creates or clears a custom label.

The first image’s dimensions determine the aspect ratio of every frame, even if its download fails. Fit each image inside its frame without cropping. Recalculate the ratio after changing the first image. A failed image leaves the title, any supporting text, sponsorship, dismissal and button usable.

## Calendar

Use the injected server clock and `Europe/Paris` for all decisions. Persist instants in PostgreSQL with time zone. A future start is the first instant of the selected local day. Starting today uses the acceptance instant. Calculate the exclusive end at the start of the day **after** the last selected day. Reject a past new start, a reversed range or a live end before today. An active correction preserves its original start even when it predates today.

For the same observation instant, a row is scheduled before its start, active from start until strictly before end, and historical from end onward. No writable status, midnight task or history copy is needed. A multi-query overview uses one read-only repeatable-read snapshot and one clock value.

| Operation              | Effect on accepted state                                                                                                                                               |
| ---------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Confirm from editor    | Create a fresh UUID from the submitted snapshot. Transfer retained draft images, then clear the draft in the same commit.                                              |
| Edit a scheduled row   | Replace the exact future target. Moving it to today applies immediate replacement rules. Preserve the draft.                                                           |
| Cancel a scheduled row | Remove only a still-future target and release its dates. It never enters history.                                                                                      |
| Correct a live row     | Replace content and applicable end date on that exact active target. Preserve its opening eligibility and all earlier clicks, even if the link is removed.             |
| Withdraw or replace    | Shorten the actual end to the acceptance instant. A confirmed replacement starts at that same instant. Neither affects later rows or permits an earlier row to resume. |
| Expire                 | The existing end becomes the actual end. History uses final content, actual instants and current totals.                                                               |

Reject a proposed period if another starts before its end and ends after its start. Adjacent periods are valid. Exclude the row being edited. For an immediate replacement, also exclude the exact active UUID the operator confirmed. Reject a missing or changed replacement target and any other overlap before ending the current publication. Apply the same rule when moving a scheduled start to today.

## Consistency and files

- Check current permission before expensive processing. Verify new files individually using the [shared decoder](../../apps/backend/src/main/java/com/blockout/backend/shared/image/ImageDecoder.java) with the [support pre-raster budget](../012-reports-feature-suggestions/plan.md#complete-submission-and-provider-boundary). Keep the accepted, orientation-normalized PNG or JPEG and its measured dimensions. Reject an invalid batch as a whole.
- Upload new parts in order through [ImageObjects](../../apps/backend/src/main/java/com/blockout/backend/shared/image/ImageObjects.java) in the private announcements namespace before starting the editorial transaction. Check the original operator and the edited publication's identity and expected stage before transfer. Validate publication dates before upload and again at acceptance. Draft dates may remain incomplete. Use [F13 cleanup](../003-shared-quality/plan.md#application-image-storage) for partial uploads and SQL outcomes.
- All editorial writes lock the singleton draft row first, even for an empty calendar. Then lock the original account and recheck the grant with [ActionAuthorization](../../apps/backend/src/main/java/com/blockout/backend/access/application/ActionAuthorization.java). Resolve retained IDs only within the exact source. Never substitute values from a newer draft for the confirmed input.
- Under the editorial lock, evaluate the exact target, expected stage and replacement against one server instant at acceptance. A midnight transition must not turn a cancellation into a withdrawal or a scheduled change into an unconfirmed replacement.
- Keep moved keys. Retire only removed or superseded files after commit, including discarded drafts and cancelled schedules. Ended publications retain **all** final files. History reads only the first image.
- Append a new Liquibase XML changeset after the immutable baseline. Include the empty draft slot, ordered associations and indexes for publication periods and descending history. Follow [F13 schema and image rules](../003-shared-quality/plan.md#runtime-data-and-consistency). Existing permission associations need no new role or automatic grant.

## Reading and results

Keep only the UUID of the last publication shown automatically on this installation, across account changes. A single ID suffices because an ended publication never resumes. Use a new AsyncStorage key. The previous marker also covered voluntary openings, so an active publication may appear automatically once more after upgrade. On the first native visibility of an automatic opening, record its ID in memory and save it locally without blocking dismissal. Voluntary openings, previews and preloading leave it untouched. If local storage cannot be read, favor showing the active publication. A failed read or write can allow a repeat after restart.

Each visible opening owns an immutable snapshot. Record one display only on first visibility for that opening, never on a slide change, preview or return from a handoff. Count each deliberate link press accepted by the native handoff guard before attempting to open the link, even when opening fails. Dismissal, including a button press without a link, emits no event. Keep the original UUID, wording, media descriptors, attribution, link and label through dismissal. A correction cannot redirect a pending click. Do not fetch a retired file through history to repair an open card. No public visibility change is inferred from a failed read.

Increment one `bigint` column atomically per received automatic display, voluntary opening or deliberate link press. Exclude these columns from ordinary editorial updates. Count against a publication that has started, including ended rows. Never expose a private row's existence through a counter response. No viewer key, delivery log, automatic resend or report of unique people. Of the three events, only automatic display starts [F11's runtime interval](../004-advertising-privacy-legal/data-model.md), independently of network success.

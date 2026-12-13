# Data model: In-app announcements

## Editorial content

One permanent draft and each confirmed announcement own the same content structure. Store the shared fields once and order images by position within their owner.

| Record        | Data                                                                                                                                | Invariants                                                                                                                         |
| ------------- | ----------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| Shared draft  | Singleton with an optional message and optional start and end dates                                                                 | An empty slot differs from a saved, incomplete message. A successful save replaces the whole draft.                                |
| Announcement  | Public UUID, message, start instant, exclusive end instant, three nonnegative totals                                                | Exactly one period per UUID. New publications start at zero. Corrections keep the UUID, original start and totals.                 |
| Message       | Wording mode, shared title and text when applicable, optional sponsor name, URL and action label                                    | No configurable audience or sponsorship flag. A nonblank sponsor identifies the whole message.                                     |
| Ordered image | Opaque image UUID, position, private object key, detected media type, oriented width and height, optional individual title and text | One owner at a time, zero to five images. Unique positions per owner. The image ID, its file and individual wording move together. |

Use shared wording for text alone or a common caption. For separate wording each image carries its own text. Require nonblank text in each applicable place on confirmation and correction. Titles are optional. Accept only complete HTTP or HTTPS links with a host, without contacting the destination. Omit the action without a link. Use “En savoir plus” for an omitted or blank label. Incomplete drafts can retain unfinished fields and images without wording. File admission and ownership checks always apply.

The first image in the current order defines the common frame from its dimensions, even if its download fails. Fit every image proportionally inside it without cropping. Recalculate the frame after changing the first image. A failed image leaves text, sponsorship, reporting, dismissal and the optional action usable.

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

For a candidate period, reject another row starting before its end and ending after its start, excluding the edited row. Adjacent ranges are valid. Check future conflicts before offering immediate replacement. Require the exact currently active UUID when confirming replacement. Recheck all ranges and that target before shortening its period. A missing, changed or no-longer-applicable target cannot authorize a different change.

## Consistency and files

- Check current permission before expensive processing. Verify new files individually using the [shared decoder](../../apps/backend/src/main/java/com/blockout/backend/shared/image/ImageDecoder.java) with the [support pre-raster budget](../012-reports-feature-suggestions/plan.md#complete-submission-and-provider-boundary). Keep the accepted, orientation-normalized PNG or JPEG and its measured dimensions. Reject an invalid batch as a whole.
- All editorial writes lock the singleton draft row first, even for an empty calendar. Then lock the original account and recheck the grant with [ActionAuthorization](../../apps/backend/src/main/java/com/blockout/backend/access/application/ActionAuthorization.java). Resolve retained IDs only within the exact source. Never substitute values from a newer draft for the confirmed input.
- Use [ImageObjects](../../apps/backend/src/main/java/com/blockout/backend/shared/image/ImageObjects.java) in the accepting transaction with the announcements namespace and existing private bucket. After file preparation and transfer, evaluate the final operation against one server instant and the expected stage. A midnight transition must not turn a cancellation into a withdrawal or a scheduled change into an unconfirmed replacement.
- Keep moved keys. Retire only removed or superseded files after commit, including discarded drafts and cancelled schedules. On rollback discard new objects. On an uncertain commit preserve both candidates for the existing private reconciliation procedure. Ended publications retain **all** final files. History reads only the first image.
- Append a new Liquibase XML changeset after the immutable baseline. Include the empty draft slot, ordered associations and indexes for publication periods and descending history. Follow [F13 schema and image rules](../003-shared-quality/plan.md#runtime-data-and-consistency). Existing permission associations need no new role or automatic grant.

## Reading and results

The only persistent reader state is the last publicly visible publication UUID per installation. A single ID suffices because an ended publication never resumes. The current run owns a single launch opportunity independently of account changes. A marker read failure skips automatic display. Mark the UUID in memory at actual visibility and save it locally without blocking dismissal. A failed local write can allow a repeat after restart.

Each visible opening owns an immutable snapshot. Record one display only on first visibility for that opening, never on a slide change, preview or return from a handoff. Count each deliberate press accepted by the native handoff guard before attempting to open the link, even when opening fails. Keep the original UUID, text, media descriptors, attribution and action through dismissal. A correction cannot redirect a pending click. Do not fetch a retired file through history to repair an open card. No public visibility change is inferred from a failed read.

Increment one `bigint` column atomically per received automatic display, voluntary opening or deliberate press. Exclude these columns from ordinary editorial updates. Count against a publication that has started, including ended rows. Never expose a private row's existence through a counter response. No viewer key, delivery log, automatic resend or report of unique people. Only the automatic visibility event starts [F11's runtime interval](../004-advertising-privacy-legal/data-model.md), independently of network success.

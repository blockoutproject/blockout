# In-app announcement interfaces

The modular backend serves the Expo app. This document records interface decisions for [F15](../plan.md). The [mobile OpenAPI 3.0.4 root](../../../contracts/http/mobile/openapi.yaml) remains the sole editable HTTP contract. Add the operations and models under `contracts/http/mobile/announcements/` before implementing consumers. Use [F13 generation and transport](../../003-shared-quality/contracts/README.md#source-composition-and-generated-outputs) for Spring interfaces and DTOs, Orval endpoints, query keys and Zod validation. No collector, push or provider API changes.

## Ordinary reading

| Operation                                  | Behavior                                                                                                                                                                                                                                                   |
| ------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /announcements/current`               | Return 200 with an optional active message. Absence is a successful response. Include its public UUID, exclusive end, ordered content, image descriptors and any link, custom label and sponsor. Exclude all editorial state and totals.                   |
| `GET /announcements/{id}/images/{imageId}` | Return the PNG or JPEG only while this exact image belongs to this active publication. Otherwise return 404.                                                                                                                                               |
| `POST /announcements/{id}/events`          | Accept one kind, `automatic-display`, `voluntary-opening` or `link-click`. Return 204 without totals or publication details, including for an unknown or not-yet-public target. Apply only the [eligible increment](../data-model.md#reading-and-results). |

Use the [ordinary request policy](../../../apps/mobile/src/features/access/ordinary-request.ts). Allow anonymous requests only for these operations and methods. Explicit maintenance bypass uses the same session credentials and header as other ordinary routes. Isolate that query from anonymous data. No installation, account, destination URL or navigation history in event bodies.

At presentation, discard a candidate if the reader has left the screen, a newer result has superseded it or its exclusive end has passed. A voluntary opening requires a fresh read. Changes after the server response take effect on the next consultation. An open card retains its snapshot. Only a deliberate link press sends `link-click`, even if opening fails. Dismissal and preview send no events.

## Operator operations

All paths below are relative to `/administration/announcements`. Require ordinary admission, a usable account and the current [F12 grant](../../013-administration-app-configuration/data-model.md#permission-projection) on every operation, including media. Use the private account query client. Access refusal or a departed owner withdraws the affected private data and invalidates obsolete callbacks.

Future summaries include the first image as an optional private `cover` with ID, URL and dimensions only. Omit it when there are no images.

| Method and relative path                          | Result                                                                                                                                                                                                                             |
| ------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET` collection                                  | 200 with current Paris day, draft presence, optional live publication with totals, and future summaries in start order. Show confirmed absence independently of the operator's display marker.                                     |
| `GET /draft`                                      | 200 with optional incomplete content and dates.                                                                                                                                                                                    |
| `PUT /draft`, `DELETE /draft`                     | Replace the shared draft and return the accepted draft, or discard it with 204. Neither changes publication state.                                                                                                                 |
| `POST` collection                                 | Confirm the submitted editor contents. Return 201, the accepted publication and its operator `Location`. Reset the draft on success.                                                                                               |
| `GET /{id}`                                       | 200 with the current live or scheduled editor state. An ended or cancelled target is unavailable.                                                                                                                                  |
| `PUT /{id}`                                       | Submit a complete correction or schedule change with the expected stage. Return 200 with the accepted state. Preserve the draft.                                                                                                   |
| `DELETE /{id}?stage=scheduled` or `?stage=active` | Cancel or withdraw the exact target in the stated stage. Return 204. A stale stage cannot authorize the other operation.                                                                                                           |
| `GET /images/{imageId}`                           | Serve only an authorized draft or editable image, or the cover belonging to an ended publication. Never expose bucket coordinates.                                                                                                 |
| `GET /history`                                    | Return 200 with up to 20 summaries and an optional opaque continuation cursor. Order by actual end then UUID, both descending. Include public ID, shared or first image title, optional cover, actual period and the three totals. |

When starting a new publication today or moving a scheduled one to today, check future periods in the displayed schedule before offering replacement. Exclude the scheduled target being moved. Only explicit confirmation supplies the expected live UUID. The server applies the [calendar rules](../data-model.md#calendar) atomically. Return 409 on conflict, missing confirmation or changed target. Identify a schedule conflict through its F15 problem type. Never replay a write automatically.

## Payloads and errors

- Use JSON for reads and event input. Content writes use one JSON `metadata` part and zero to five repeated `images` parts. Submit the confirmed wording, ordered entries, sponsor, link, label and applicable Paris calendar dates. Draft fields may be incomplete. Preview needs no publication call.
- Keep `title` optional in the shared transport models. On publish or change the backend requires a nonblank shared title or a nonblank title per image in individual mode. `text` is optional in either mode. An invalid confirmation returns 422.
- `actionLabel` is an optional customization independent of `url`. Omit it on reads when missing or blank. Retain every explicit nonblank label. The client resolves [FR-004](../spec.md#functional-requirements) on display and leaves an uncustomized field empty on edit.
- Each ordered entry uses a retained image ID from the edited source or consumes the next new file in multipart order. Use each retained ID at most once, match each new part to one entry and limit the total to five. Do not deduplicate files by name or content. Keep the existing 5 MiB file and 26 MiB request limits. The client never supplies storage keys.
- Use the existing Orval repeated-file hook pattern and [Spring multipart convention](../../012-reports-feature-suggestions/contracts/README.md). Share the concrete JSON-plus-repeated-files adapter with F10. Let native Fetch set boundaries. Read binary operations as blobs. Use server-issued media references on the backend origin only.
- Follow [F13 HTTP conventions](../../003-shared-quality/contracts/README.md#shared-http-behavior) for titled schemas, closed inputs, additive responses, no-store headers and Problem Details. Use 400 for malformed input, 401/403 for access refusals, 404 for unavailable resources, 409 for conflicting periods or targets, 413/415 for size or media refusal and 422 for invalid resulting content. Preserve [F12 typed unavailability](../../013-administration-app-configuration/contracts/README.md#bypass-and-errors). Do not expose private facts through public failures.

## Shared consumers

Extend the [access schema](../../../contracts/http/mobile/access/schemas.yaml) with optional `permissions.manageAnnouncements` on all account producers. Only literal true enables controls. Preserve old account readers and the public access-check shape. The [F10 support contract](../../012-reports-feature-suggestions/contracts/README.md) stays unchanged.

# F15 data model

## Publication slots

PostgreSQL owns two fixed rows keyed by format, card and banner. A slot has an internal JPA version and either no publication or a complete publication snapshot with a UUID and an optional UTC end instant. Store the two formats as typed content. Card page rows belong to the current card snapshot and are read in their one-based order.

| Entity / fields                                                                | Content and constraints                                                                                                                                                |
| ------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| PublicationSlot `format`, `revision`, `publicationId`, `endsAt`                | `card` or `banner` with an internal optimistic version, a nullable current UUID and an optional UTC end instant.                                                       |
| CardContent `pages`, `textMode`, `sharedCopy`, `action`, `palette`             | One to seven pages in order. Select shared or per-image text. The optional action and palette apply to the publication.                                                |
| CardPage `position`, `objectKey`, `mediaType`, `dimensions`, `altText`, `copy` | One-based position, private key, detected JPEG/PNG type, accepted dimensions, text alternative for essential information, optional per-image title and secondary text. |
| BannerContent `text`, `tone`                                                   | A short message and either informational or disruption tone.                                                                                                           |
| SeenCard `publicationId`                                                       | One UUID stored in the app container after native presentation.                                                                                                        |

`CardContent.palette` carries optional footer and action colors as opaque RGB colors. Use theme defaults for absent values and the app contrast helper to select readable ink. `CardContent.action` carries a label paired with one typed Blockout destination or an HTTPS URL.

The card's text setting selects both optional text fields together. A missing per-image field is empty. The action label and destination are supplied together. The first page's dimensions determine the common media frame. All other images retain their proportions inside it.

## Lifecycle

Initialize both slots empty in an additive Liquibase changeset. A publication gets a fresh UUID even when the operator deliberately publishes equivalent content again. Publish compares the expected current UUID, including null for an empty slot. Withdraw matches the UUID to remove. Apply the version check and all slot, content and page writes in one transaction. Each command changes a single slot. The ordinary read projects both slots and the ordered card pages from one consistent statement. The server clock omits ended publications from ordinary metadata and image reads. The authorized settings read retains the slot's current UUID after expiry so the operator can replace or withdraw it.

Validate file count, actual JPEG/PNG content, bounded decoded dimensions, 5 MiB per file and 25 MiB combined before publication. Keep the validated bytes in the existing private S3 bucket through the shared image owner. Use fresh keys on publish, discard new objects after rollback, and clean obsolete objects after a committed replacement or withdrawal. Retain the shared private cleanup diagnostics for unresolved storage outcomes. Expiry is a read-time condition.

## Draft and presentation

The mounted administration form owns the transient draft and its local files, including order and preview. A refusal or failed publish leaves that visit's draft available for manual correction or retry. PostgreSQL owns only the current published state.

The app keeps the latest presented card UUID in installation-local AsyncStorage independently of sign-in state. The presentation owner records the UUID only when the card is shown. Banners have no local presentation receipt. The server receives no device identifiers, presentation events or read history for F15.

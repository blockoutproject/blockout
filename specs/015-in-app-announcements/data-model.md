# F15 data model

## Publication slots

PostgreSQL owns two fixed rows keyed by format, card and banner. A slot has an internal JPA version and either no publication or a complete publication snapshot with a UUID and an optional UTC end instant. Store the two formats as typed content. The card slot owns its current page collection, keyed by one-based position. Media references use the current publication UUID and position.

| Entity / fields                                                                | Content and constraints                                                                                                                                                |
| ------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| PublicationSlot `format`, `revision`, `publicationId`, `endsAt`                | `card` or `banner` with an internal optimistic version, a nullable current UUID and an optional UTC end instant.                                                       |
| CardContent `pages`, `textMode`, `sharedCopy`, `action`, `palette`             | One to seven pages in order. Select shared or per-image text. The optional action and palette apply to the publication.                                                |
| CardPage `position`, `objectKey`, `mediaType`, `dimensions`, `altText`, `copy` | One-based position, private key, detected JPEG/PNG type, accepted dimensions, text alternative for essential information, optional per-image title and secondary text. |
| BannerContent `text`, `tone`                                                   | A short message and either informational or disruption tone.                                                                                                           |
| SeenCard `publicationId`                                                       | One UUID stored in the app container after native presentation.                                                                                                        |

`CardContent.palette` carries optional footer and action colors as opaque RGB colors. Use theme defaults for absent values and the app contrast helper to select readable ink. `CardContent.action` carries a label paired with one typed Blockout destination or an HTTPS URL.

The card's text setting selects both optional text fields together. A missing per-image field is empty. The first page's dimensions determine the common media frame. All other images retain their proportions inside it.

## Lifecycle

- **Publish** changes an empty or occupied slot to a complete snapshot with a fresh UUID. Compare the expected UUID, with null for an empty slot. Deliberate republication of equivalent content still creates a fresh UUID.
- **Withdraw** changes a matching occupied slot to empty. Compare the target UUID before clearing it.
- **Expire** makes the snapshot ineligible at read time. The server clock filters the ordinary snapshot and image reads. The stored UUID remains available to Administration until withdrawal or replacement.

Initialize the slots empty in an additive Liquibase changeset. Each command changes one slot, its content and its pages in the same versioned transaction. The ordinary read returns a consistent snapshot of both slots and the ordered card pages.

Validate file count, actual JPEG/PNG content, the shared decoded-image budget, 5 MiB per file and 25 MiB combined before publication. Validate each image in turn using the shared decoder and keep the original bytes in the existing private S3 bucket. Use fresh keys and reuse [F13 image cleanup](../003-shared-quality/plan.md#application-image-storage) for commit, rollback and unknown outcomes.

## Draft and presentation

The mounted administration form owns the transient draft and its local files, including order and preview. A refusal or failed publish leaves that visit's draft available for manual correction or retry. PostgreSQL owns only the current published state.

The app keeps the latest presented card UUID in installation-local AsyncStorage independently of sign-in state. The presentation owner records the UUID only when the card is shown. Banners have no local presentation receipt. The server receives no device identifiers, presentation events or read history for F15.

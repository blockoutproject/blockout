# Quickstart: validate the F13 foundation

Use the [repository setup](../../README.md#local-development) and the [F13 specification](spec.md). Choose checks for the boundary you changed and use synthetic fixtures.

## Prerequisites and commands

Run the [standard verification](../../README.md#verification) from the repository root.

```sh
npm run verify
```

## Contract boundary

Check the [OpenAPI contracts and their consumers](contracts/README.md) together. Exercise valid, malformed and additive messages through the actual adapters. When generator configuration changes, check clean regeneration and compile the affected consumers.

## Mapping and conversion

### Java coverage

Check omitted and explicit-null values, time and numeric conversion, and retention of identities and managed state in the owning tests.

### Mobile coverage

Check request intent, generated response validation before caching, and the difference between unknown, empty and refused data.

### Verification and review

Use the existing test for the changed boundary and record any checks that require a native or provider environment.

## Application transactions

Use PostgreSQL integration tests to verify authorization, rollback and retained state. Exercise partial success and uncertain outcomes through the [owning feature plans](../../README.md#specifications).

### Shared backend reads, images and authority

Check current visibility and permissions through the real HTTP and persistence paths. Use synthetic images and verify that a failed replacement preserves the accepted image.

## Mobile identity, reads and commands

### Authorization and private resources

Switch between accounts, guest state and blocked access. Check that private reads, cached resources and late callbacks stay with their owning identity.

### Commands and forms

Exercise omitted values, explicit clears, failed submissions and draft retention. Verify that recovery rereads current state without replaying a write.

## Native UI and approved design

Compare a representative use of each changed role with its [approved design](spec.md#evidence-scope) on native iOS and Android builds. Match viewport width, text scale, theme, data and interaction state. Compare content bounds, insets, baselines, line breaks, shape and color. Check linked values in the design source before adjusting a token.

Fix shared discrepancies at their owner and recheck affected callers. Include a compact layout with larger text. Keep the reference, matching captures and any justified system differences in the existing delivery evidence.

### Sporting rows

Compare teams, pools and clubs in [Search](../008-search-discovery/quickstart.md#result-rows-and-traversal), both [Following lists](../009-following-personal-feed/quickstart.md#personal-team-and-pool-lists) and [Club teams](../007-sporting-consultation/quickstart.md#sporting-surfaces) with synthetic data.

- Check the same row silhouettes during initial loading, a Search swipe preview and the Following account wait. Delay, fail or omit logos as rows recycle. Once text appears, the round slot keeps its neutral glyph until the correct logo appears without moving the text or list. Check that calendar and notification artwork is unchanged.
- At compact width with enlarged text, check that full names and badges wrap in [display order](spec.md#platforms-accessibility-and-bounded-continuity). Include distinguishing final digits and missing details. Verify one accessible link per row, including two identical-looking rows with distinct destinations. Check the return position with unchanged data. Include reduced motion and the last row.

### Controls, appearance and accessibility

In both appearances compare the portrait, identity status, [Pro signature](../006-pro-subscriptions/quickstart.md#current-account-appearance-comparison), announcement shortcut and contact rows. Compare Match, Team and Pool with the same division. Check one primary across badges and scores, equal tab weight and neutral follow and navigation.

At compact width and large text, check Back, Close, Edit, grouped controls and sheets. Compare a confirmed logo, fallback and loading state. Check contrast and focus during selection, progress and an appearance change.

Compare administrative editors and [search screens](#paging-chrome-and-navigation). Verify draft retention beneath previews, reflow, simultaneous platform rows, clear versus reset, empty and failed reads, continuation and permission changes.

### Feedback and read recovery

Exercise loading, missing content, partial failure and Retry on the owning screen. Retain authorized content and let the next successful read replace it.

### Paging, chrome and navigation

Scroll colored content past the fixed controls on Home, Following, Notifications, the Profile overview and announcement history. Check the system edge where supported and a solid fallback elsewhere, including reduced transparency. Navigation buttons remain opaque in both themes. Return to a scrolled Home without a flash, date shift or position change.

Use the [Club to Pool journey](../007-sporting-consultation/quickstart.md#compact-sporting-headers). Check Back and Edit alignment, status clearance, rail distribution and both scroll limits. Verify equal weight, legible labels and solid selection during swipes with light, dark and missing division colors. Check that sporting headers stay opaque. Scroll Match beyond the score and sets, then back. Check the [compact result and fallback status](../007-sporting-consultation/quickstart.md#match-recap-and-missing-facts).

Compare [Search](../008-search-discovery/quickstart.md#mobile-journey) with the five administrative search screens in both themes. Scroll and check the same rounded matte field, optional Filters button and solid background up to the status area. At large text sizes, verify that administrative Back, titles, contextual actions and the first result remain accessible.

- Compare the rail and indicator with Search during taps, swipes and cancellations. On Liens vidéo the field stays above À traiter, Actifs and Tous. On Collecte it appears above Suivi and Sources only when Sources is selected and authorized. Verify unchanged criteria and list positions on return.
- Check the field below navigation without tabs in both Bilan contexts, Mapping des poules and Divisions. Verify the provider and season or club family on Bilan, the selected season on Mapping and authorized creation on Divisions. Exercise each list’s existing input, filter and refresh behavior.
- Compare Filters on Search, Liens vidéo, Sources, Bilan and Mapping. Check badges for unrestricted values, plain options with one check and Back to the draft. Reset, dismiss and reopen. Only Apply changes the list. At large text sizes, reach both stacked actions. On Divisions, select a status directly and verify that the search text remains.

With [history fixtures](../015-in-app-announcements/quickstart.md#editorial-workflow), compare opening from Annonces and direct entry at `/administration/announcements/history`.

1. Verify one Back beside “Historique”, the iOS “Annonces” Back menu where provided and Android alignment with the overview. Check system gestures and the actual previous screen, including a parent stack. Without a predecessor Back opens Home once.
2. Scroll “Heure de Paris” past the header and back. Check empty, refresh, read failure, Retry and last row. A failed next page retains authorized rows without duplicates. Refusal clears rows and totals. Late responses cannot cross accounts.
3. Apply the [native matrix](spec.md#platforms-accessibility-and-bounded-continuity). Keep focus, native feedback and clearance through appearance, motion, transparency and text-size changes. Record the [limits](#native-qualification-limits).

### Profile, forms and contextual sheets

Compare Profile and Club Infos with an optional section present and absent. Verify one gap between visible sections and a smaller gap below each heading, including with enlarged text.

Compare [Search](../008-search-discovery/quickstart.md#mobile-journey), personal and Club selectors. Confirm consistent open rows, a visible check with long text and equal treatment of global and individual choices in each context. Reach the final option and actions, dismiss and reopen, checking the draft.

### Single-image fields

Use synthetic PNG and JPEG files. Exercise selection, crop, cancellation and retention of the accepted draft after an invalid choice.

### Native qualification limits

Record the build, platform, accessibility setting and observed result for each applicable check.

## Native build candidates

Use the native variant that exercises the changed behavior. Maintainers record exact signed candidates and hosted checks privately.

## Data and schema

Use disposable PostgreSQL and the existing [schema and startup verification](plan.md#runtime-data-and-consistency). Check schema validation under the application role and run migrations with the migration role.

### Restore into the new baseline

On disposable PostgreSQL, apply the full changelog to an empty schema. For a schema change, also start from the running server tag's schema with synthetic data. Apply the candidate migration twice. Check the expected Liquibase history, no pending changes on the second pass, retained data and sequences, and recovery from a failed migration. Exercise the readers and writers that can overlap during replacement, including the [collector and backend](../001-source-acquisition/quickstart.md#paired-collector-and-backend-rehearsal).

### Local image testing

Use the existing S3 test double and synthetic files to verify upload, authorized read, replacement and removal. Pause a PUT and complete a competing write on PostgreSQL. Verify the original target and current authority at acceptance. Check partial batches, lost upload acknowledgements and both candidates after a lost commit acknowledgement against the [storage rules](plan.md#application-image-storage).

### Hosted preproduction

Follow the [candidate and rollout checks](../../MAINTAINING.md#validate-a-candidate-in-preproduction). Record the Candidate ID, revision, running digests, readiness and behavior with supported mobile versions in the private operations guide.

### Preproduction application images

Qualify the owning image flow in an authorized environment with test fixtures. Check access and retention before and after the change.

## Application diagnostics and health

Verify aggregate readiness. Run each service's `LoggingIntegrationTest` with synthetic fixtures. Compare the console and ordinary file for one copy of each expected event with safe technical context. Run the [server erasure checks](../005-accounts-identity/quickstart.md#server-erasure) for the private exception.

Check [sporting diagnostics](contracts/README.md#sporting-diagnostics) with controlled FFVB and LNV reads, a corrected score and a rollback. Verify that only changed committed finals outside reconstruction appear and that repeated refusals retain their count.

Run `ReadMatchCalendarIntegrationTest` against disposable PostgreSQL to verify the existing 503 response when a blocked calendar read loses its connection and a successful read after the lock is released. `HealthIntegrationTest` covers an unresponsive database at the native readiness endpoint.

### Mobile error filtering

Use the existing mobile observability tests with synthetic events to verify local filtering and default reporting settings.

## Retained data and club-logo continuity

### Current restrictions and compatible data

Restore synthetic state to a disposable database. Verify that current account, rights and visibility rules govern subsequent reads and writes.

### Protected-logo handoff

Exercise exact identity matching and read-only legacy associations with test fixtures. The [transition specification](../014-v1-v2-transition/spec.md) owns real retention and cutover decisions.

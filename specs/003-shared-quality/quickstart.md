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

Compare the changed flow with the [approved design scope](spec.md#evidence-scope) using a compatible native build.

### Sporting rows

Use the [mobile setup](../../README.md#mobile) and synthetic data. Run `npx nx run mobile:test`. In component tests, verify a single named, busy `progressbar` per loading group. Assert the visible facts and exact ID passed on press. Remove expectations for list halos and hidden subtitles while retaining matching and recovery coverage.

On iOS and Android, in both light and dark themes, exercise [Search teams, pools and clubs](../008-search-discovery/quickstart.md#result-rows-and-traversal), [followed teams and pools](../009-following-personal-feed/quickstart.md#personal-team-and-pool-lists) and [Club teams](../007-sporting-consultation/quickstart.md#sporting-surfaces). Check the full name, visible details, contrast and one named link to the correct resource. Return to the still-valid list.

Distribute [A43](spec.md#user-scenarios--testing) across these checks. On a compact phone with enlarged text, compare long names ending in different numbers and a long division or city. Check wrapping, badge clearance, centered artwork and the final reachable row. Open two identical-looking entries with distinct IDs and verify both destinations. Include a row with no supporting details. Delay or fail a logo, then scroll through recycled rows. The fallback stays readable, text and position stay stable and no previous crest appears on another identity. Check the first visible rows with reduced motion. Verify that detail headers, calendar groups, Match and inbox cards retain their artwork. Record actual devices, settings and gaps under [native qualification limits](#native-qualification-limits).

### Controls, appearance and accessibility

Compare the Profile identity with its neutral grouped rows in both appearances. Compare the outer edge of Profile groups, Match panels, collection destinations and mapping cards. Check that internal rows keep only their separators. Enlarge the text in collection follow-up and verify that a multi-digit count stays with its label while long labels can wrap. Check the quiet identity tint, unchanged artwork bounds, Pro accent where eligible and the single rim around the announcement shortcut.

Check single and grouped header actions on both sides in light and dark appearances at compact widths. Include Back, Close, filters, an administration screen, a sheet and a document viewer. Hold shared actions and check visual stability outside the approved exceptions. Verify [Search controls](../008-search-discovery/quickstart.md#mobile-journey) with their platform feedback. In both themes, check that the page background continues through the fixed header, the field stays distinct and scrolling results never show behind the controls. Check the system Back control on announcement history separately under [navigation](#paging-chrome-and-navigation). Check pending states, functional indicators, the centered Match score and touch targets (44 pt on iOS, 48 dp on Android, retaining larger controls). Check that passive artwork and content actions are unchanged.

Compare the administration editors, season status, Suivi, Sources, Bilan, Divisions, Mapping and moderation in both appearances at compact widths and with enlarged text. Check that the local preview keeps the draft, both platform rows can stay open and the action pairs reflow. Contrast field clear, criteria reset, true empty, required read failure and failed continuation. Check Back, current grants and the initial loading layout. Separate synthetic screen checks from authenticated saves and provider evidence.

Compare Login, filters, Profile, a team, a match and operator controls in both appearances. Check subtle neutral highlights, secondary controls, the satin season trigger, plain text actions, checked classification and contextual sporting contrast. Compare the public announcement action with its inert preview. Hold and cancel presses on buttons, links and both tab bars. Outside the Search, announcement history, Club, Team and Pool header press exceptions, opacity, outlines, shadows and selection should stay unchanged. Verify visible focus and that the bottom indicator follows the destination as soon as it gains focus. On Team and Pool, compare a light and a dark division. Check the tinted tab indicator, solid follow action, neutral counter and contrasting text. Check that Club and identities without a division color share the plain tab surface in both themes. Check that the selected tab stays readable during a swipe, the bottom bar stays frosted behind its separate indicator and that a theme change retains the current view. At 320 logical points and enlarged text, check collection, moderation and version actions for stacking and reachable labels. Increase and restore the system text size with the form mounted. Check both the current layout and a fresh launch. Exercise disabled and pending controls, including image changes and safe Retry. Keep provider screens outside this comparison.

Check light and dark appearance, enlarged text, reachable controls and the accessibility settings relevant to the change.

### Feedback and read recovery

Exercise loading, missing content, partial failure and Retry on the owning screen. Retain authorized content and let the next successful read replace it.

### Paging, chrome and navigation

Check native scrolling, pagination, return context and tab or header behavior in the screens affected by the change.

Follow the [Club, Team and Pool scenarios](../007-sporting-consultation/quickstart.md#compact-sporting-headers). Compare Back and authorized Edit on Android and on iOS with and without glass. Check balanced spacing around the navigation row and the same solid division badge before and after collapse. Check that the active tab has a heavier label and a soft, borderless fill. Verify both label colors through swipes with light, dark and missing division colors. Check the selected layout outline against the page in both standings layouts. Check system Back and touch targets during loading, failure and normal use. Record [native qualification limits](#native-qualification-limits).

For announcement history, use the [local mobile setup](../../README.md#mobile), a synthetic operator with `manageAnnouncements` and the [F15 history fixtures](../015-in-app-announcements/quickstart.md#editorial-workflow). Run `npx nx run mobile:test` and start Metro with `npx nx run mobile:serve` for compatible iOS and Android development builds.

1. Open Profil → Administration → Annonces → Historique. Check one “Retour” and a left-aligned “Historique”. Return to the overview with the button and separately with each supported system gesture or hardware Back. On iOS, long-press Back and confirm the overview is named “Annonces” rather than a route key. Confirm the overview keeps its shared header.
2. Open `/administration/announcements/history` directly at launch and while running. Inspect the actual stack. Check Back with a previous destination in a parent stack and no earlier announcement route. With no previous destination, press the header button and confirm Home opens without an extra overview or a return loop.
3. Exercise loading, empty results and “Actualiser”, a full read error and “Réessayer”, then a populated list. Scroll “Heure de Paris” behind the bar and back to the top. Check initial clearance, the progressive fade, sharp controls, the visible refresh indicator and the last row. Expect no jump, flash or duplicate header after retry. Fail the next page temporarily, retain authorized rows, retry and check for duplicates.
4. Without permission, verify the existing access gate prevents entry. If the next page is forbidden, verify the history rows and totals disappear. Switch accounts during a read and confirm a late response cannot expose the previous account’s history.
5. Apply the [FR-029 and FR-030 matrix](spec.md#platforms-accessibility-and-bounded-continuity). Switch appearance with the screen open and confirm navigation is preserved. Compare compact width, enlarged text, reduced motion and supported transparency settings. Verify the full heading name, usable targets and native press feedback. Check the iOS chevron and title together, including the soft edge on iOS 26 and later. On the same Android device, compare the overview with both history entry paths in each theme. Check that the 48 dp Back target and title start at the same horizontal positions. Verify the circle, outline and arrow remain visible without clipping or tint changes. Record actual versions, any unavailable runtime and the native result separately from the design preview.

### Profile, forms and contextual sheets

Check keyboard behavior, draft retention and dismissal in a representative field or sheet.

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

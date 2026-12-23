# Quickstart: validate sporting consultation

## Prerequisites and setup

Follow the [local development setup](../../README.md#local-development) and [verification commands](../../README.md#verification). Use synthetic sporting data and a compatible native client for changed mobile interactions.

## Scenarios and expected outcomes

- Open Club, Team, Pool and Match with a public session. Hidden resources remain unavailable and missing optional information leaves independent sections usable.
- Change a season or tab, then return. The selected resource, ordinary navigation and scene positions follow the [specification](spec.md).
- Read a calendar and standings from the same fixture. Calendar order and published numbers and statistics remain consistent with the accepted facts.

### Native map cases

Test no location, partial locations and colocated teams on a compatible local client. Verify selectable teams, reachable controls and available attribution.

## Validation scope

Use the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). Record what the local runtime exercised. Provider-backed checks use their own approved environments.

### Native time presentation

Compare date-only and timed matches across time zones and a daylight-saving boundary. Unknown times stay unknown.

### Complete-day calendar qualification

Use gaps and more than one page of dates. Verify complete days, stable order and no duplicated matches. Retry a failed continuation from the retained list.

### Official standings and participant reads

Compare a published row, an unmatched row and a known team without an official row. Keep published statistics and separate participant reads. At default and enlarged text sizes, compare 10 J, 7 G and 3 P in the list and below the podium. Each value stays beside its label, including when a pair moves to the next line. Check two-digit ranks and the vertical podium statistics separately.

### Participation titles

Verify the labels for an available or missing division and season through the participant view. Open a long, wrapping pool name at enlarged text size and return to the same standings. The link stays neutral and the layout controls remain reachable.

### Sporting surfaces

On iOS and Android in both appearances, use synthetic divisions with light, dark and mixed gradient stops, plus a case without a division.

- Under [shared row checks](../003-shared-quality/quickstart.md#sporting-rows), choose a different Club season. Check that the selector shows it once and that only teams from that season appear. Open a team, return to its position and confirm the independent Home selection. Include a team with an inherited crest and one without a division.
- Scroll a multi-match pool in Home and Team calendars. Check the continuous tint, single heading halo, quieter identity tint, even match spacing, a fine perimeter on the group only and neutral team separators. Check that the softer shadow under each match remains continuous at cell joins and during loading. Hold a match, linked standings entry and Match summary row. Their appearance should stay unchanged.
- Hold and cancel each layout option without an extra frame or a layout change. Switch Team and Pool standings between Cards and List with and without reduced motion. Check that the indicator starts moving on activation, slides smoothly and settles immediately under reduced motion. Reverse a slide before it finishes and check the final selection. Start with visible versioned logos. On iOS with a three-column podium, switch List to Cards and back at least twice without leaving the screen. Verify that every switch preserves the logos without placeholders or extra downloads. Check that the card shadow remains outside and each halo stays inside its rounded edge. Check the selected radio state and the heavier checked glyph even on white or black. Team uses the borderless division indicator with a subtle vertical gradient where contrast permits. Pool stays neutral. Without a division, both use a thin outline.
- Compare the division sample with the contribution and moderation ribbons. Verify readable text with artwork present and absent. An unsafe gradient should yield the primary fill under text while the sample preserves all authored stops.

### Participant map checks

Check that selecting a marker links to the intended team and preserves the current scene on return.

### Compact sporting headers

Run `npx nx run mobile:test` from the repository root. Start the compatible development client with `npx nx run mobile:serve`. On iOS and Android in both themes, use the [shared native checks](../003-shared-quality/quickstart.md#paging-chrome-and-navigation). Scroll Team, Club and Match to check their existing compact headers. For Pool, exercise [A02](spec.md#user-scenarios--testing) and [SC-009](../003-shared-quality/spec.md#success-criteria).

1. At compact width (include 320 logical points) and enlarged text, compare two names differing only in the last word. Check the full centered title, aligned logo and wrapping badges. Try “Prénationale”, a season and “Masculin” without a format, then a long division. Verify one division line, full accessible names, supporting context and no layout shift on a failed logo. Repeat without a division.
2. Open as a guest, a member and an authorized editor. Check Back, the permitted edit action and the existing guest invitation. As a member on “À venir”, follow and unfollow. Verify each confirmed label, icon and count, the unchanged selected tab, solid action and neutral count within the curve. Repeat with the count unavailable.
3. Switch List and Cards on “Classement”. Leave one list partly collapsed and another at a sticky date. Drag over the identity, reverse and cancel a swipe, then jump directly to “Carte” and back. Check a single centered identity, uninterrupted background, opaque folded header, retained offsets and date clearance. Only the interactive map keeps horizontal gestures. Repeat with reduced motion and return to the top.
4. Follow an old link to a hidden pool, then simulate a network failure on an available pool. Check distinct feedback, no disclosure, Back and scoped recovery. Fail a standings or calendar read separately. Keep the identity and other tabs usable. At enlarged text, scroll to “Réessayer” above the bottom controls and verify that only the affected read retries.

### Match recap and missing facts

Cover upcoming, provisional, final, special and unavailable results. Verify that the compact header and recap agree without inventing a score or time.

### Sporting recovery and match rereads

Fail an initial read and a continuation separately. Confirm that Retry affects the failed read and preserves current authorization and navigation context.

### Match document cases

Use synthetic eligible, missing, invalid and interrupted PDF responses. Verify safe refusal or retry, native opening and return to the same Match.

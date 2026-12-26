# Quickstart: validate sporting consultation

## Prerequisites and setup

Follow the [local development setup](../../README.md#local-development) and [verification commands](../../README.md#verification). Use synthetic sporting data and a compatible native client for changed mobile interactions.

## Scenarios and expected outcomes

- Open Club, Team, Pool and Match with a public session. Hidden resources remain unavailable and missing optional information leaves independent sections usable.
- Change a season or tab, then return. The selected resource, ordinary navigation and scene positions follow the [specification](spec.md).
- Read a calendar and standings from the same fixture. Calendar order and published numbers and statistics remain consistent with the accepted facts.

### Native map cases

Test missing, partial and shared locations. Check marker selection, team cards, missing records, participant Retry and reachable attribution. Only an interactive map captures horizontal gestures.

## Validation scope

Use the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). Record what the local runtime exercised. Provider-backed checks use their own approved environments.

### Native time presentation

Compare date-only and timed matches across time zones and a daylight-saving boundary. Unknown times stay unknown.

### Complete-day calendar qualification

Use gaps and more than one page of dates. Verify complete days, stable order and no duplicated matches. Retry a failed continuation from the retained list.

### Home calendar

Run `npx nx run-many -t lint typecheck test -p mobile` and start Metro with `npx nx run mobile:serve`. Use a signed-in test account on iOS and Android in both themes. In one [season](../009-following-personal-feed/quickstart.md#integrated-personal-season-and-calendar), follow two pools with matches on the same day and a team playing in the first pool.

1. Delay the initial account, season and calendar reads in turn. Check the same neutral calendar placeholders during each wait and while swiping from “À venir” to “Terminés” for the first time. Verify one loading announcement for the active read and no invented match status. Scroll through two pools on one day and into the next. The centered date enters with the first pool, pins just below the tabs and yields to the next date without a full-width strip. Check the year in the accessible heading and immediate display with reduced motion.
2. Use two simultaneous matches in the first pool, one involving the followed team. Each appears once. Open the pool heading and each card, including a tap on the badge. Check the three distinct destinations and return to the same tab, season and position. Refresh, retry a failed next page and reach the last card above navigation.
3. At 320 logical points with enlarged text, check a long pool name, unequal team names, missing artwork and a missing division. Verify full labels, aligned logos, a centered upright value on a contrasting fill and a continuous pool tint between cards. Revisit recycled rows.
4. Compare the [badge and banner](data-model.md#calendar-derivation) with their accessible labels. Check a known time and a date alone in Upcoming. In Completed, include a missing result, `3–0` and `3/F`. Exercise provisional and unconfirmed results in both tabs. Check that the time never replaces a result.

### Official standings and participant reads

Compare a published row, an unmatched row and a known team without an official row. Keep published statistics and separate participant reads. At default and enlarged text sizes, compare 10 J, 7 G and 3 P in the list and below the podium. Each value stays beside its label, including when a pair moves to the next line. Check two-digit ranks and the vertical podium statistics separately.

### Participation titles

Verify the labels for an available or missing division and season through the participant view. Open a long, wrapping pool name at enlarged text size and return to the same standings. The link stays neutral and the layout controls remain reachable.

### Sporting surfaces

On iOS and Android in both appearances, use synthetic divisions with light, dark and mixed gradient stops, plus a case without a division.

- In [Club Teams](../003-shared-quality/quickstart.md#sporting-rows), check that the heading counts the current season’s teams and that Home keeps its own selection. Include an inherited crest and a team without a division. An empty list keeps the selected season. A club without seasons has no selector. A failed read does not show another season’s teams.
- Scroll a multi-match pool in Club, Team and Pool calendars. Check lateral and stacked dates, continuous tint, single heading halo, even match spacing, a fine perimeter on the group only and neutral team separators. Check that the softer shadow under each match remains continuous at cell joins and during loading. Hold a match, linked standings entry and Match summary row. Their appearance should stay unchanged.
- Hold and cancel each layout option without an extra frame or a layout change. Switch Team and Pool standings between Cards and List with and without reduced motion. Check that the indicator starts moving on activation, slides smoothly and settles immediately under reduced motion. Reverse a slide before it finishes and check the final selection. Start with visible versioned logos. On iOS with a three-column podium, switch List to Cards and back at least twice without leaving the screen. Verify that every switch preserves the logos without placeholders or extra downloads. Check that the card shadow remains outside and each halo stays inside its rounded edge. Check the selected radio state and the heavier checked glyph even on white or black. Both selectors stay neutral. The Team list marker retains the division color.
- Compare the division sample with the contribution and moderation ribbons. Verify readable text with artwork present and absent. An unsafe gradient should yield the primary fill under text while the sample preserves all authored stops.

### Participant map checks

Check that selecting a marker links to the intended team and preserves the current scene on return.

### Compact sporting headers

Run `npx nx run mobile:test` and start Metro with `npx nx run mobile:serve` from the repository root. Use compatible iOS and Android clients in both themes for [SC-009](../003-shared-quality/spec.md#success-criteria). Prepare a club with two seasons and a team in two pools.

1. Open Club on Infos and scroll partway. From Teams, dismiss the season sheet, then select another season. Teams and both calendars switch together. Infos retains its position. Open the team with two participations. It starts on “À venir”. Check “Le club” opens the right club and go back. On an unaffiliated team its row takes no space.
2. Open the second participation, check its exact pool and partly fold Classement. Switch to Carte, return to Classement and check the same partial fold. Back restores the Team participation, then Club Teams with the chosen season and list position.
3. On each page, leave adjacent tabs at different offsets. Drag over the identity, cancel a swipe and jump across tabs. Check one centered identity, pinned tabs, opaque collapsed navigation and clear sticky dates. Repeat with reduced motion. Check [Map gestures](#native-map-cases) separately.
4. At 320 logical points with enlarged text, compare names differing only in the last word. Check full names, wrapped badges and accessible compact labels. Repeat with missing artwork and classification. Verify the passive Club locality with partial and restricted data.
5. Check guest invitations and permitted edits. Follow and unfollow Team and Pool on “À venir”. Check the retained tab, confirmed label and neutral count, including “Indisponible”. Club offers no follow action.
6. Compare a hidden resource with a network error (A05). Check safe Back and distinct feedback. Fail a tab separately. Keep the others usable. With enlarged text, reach “Réessayer” above the bottom controls. Confirm only the failed read retries.

### Match recap and missing facts

Cover upcoming, provisional, final, special and unavailable results. Verify that the compact header and recap agree without inventing a score or time.

### Sporting recovery and match rereads

Fail an initial read and a continuation separately. Confirm that Retry affects the failed read and preserves current authorization and navigation context.

### Match document cases

Use synthetic eligible, missing, invalid and interrupted PDF responses. Verify safe refusal or retry, native opening and return to the same Match.

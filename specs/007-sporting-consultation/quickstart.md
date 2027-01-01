# Quickstart: validate sporting consultation

## Prerequisites and setup

Follow the [local development setup](../../README.md#local-development) and [verification commands](../../README.md#verification). Use synthetic sporting data and a compatible native client for changed mobile interactions.

## Scenarios and expected outcomes

Open public Club, Team, Pool and Match pages as a guest and a member. Check missing data, restrictions, authorized actions and ordinary Back. Use both themes on iOS and Android, including a compact width with enlarged text.

### Native map cases

Test missing, partial and shared locations. Check marker selection, team cards, missing records, participant Retry and reachable attribution. Only an interactive map captures horizontal gestures.

## Validation scope

Use the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). Record what the local runtime exercised. Provider-backed checks use their own approved environments.

### Native time presentation

Compare date-only and timed matches across time zones and a daylight-saving boundary. Unknown times stay unknown.

### Complete-day calendar qualification

- In both categories on Home, Club, Team and Pool, scroll through two pools on the same day and across a page boundary. Check the sticky date with italic day number, accessible year, stable order, complete days, gaps and no duplicates. At the bottom of the first page, fail and retry continuation. Compare the pinned date and the last visible match during failure, loading and successful append. Both must stay in place until the next gesture.
- Open simultaneous matches from different areas of each card. Each opens only its own Match. Same-name pools on Team open distinct destinations. On Pool, its heading is passive. Club keeps its own season. Check return and the last card above navigation.
- At compact width with standard and enlarged text, pair a short team name with one that overflows at 60%. Check the two reserved lines under each aligned logo, the trailing ellipsis and both full accessible names. Compare the midpoint of the time, score or status with the midpoint of each logo and name block. Verify full pool headings, independent badges, a thin score separator, a continuous group tint and the neutral fallback. Check missing times, missing results, `3–0`, `3/F`, provisional and unconfirmed results against the [decision table](spec.md#match-presentation-decision). Announce qualifications once.

### Home calendar

In [one season](../009-following-personal-feed/quickstart.md#integrated-personal-season-and-calendar), follow a pool and one of its teams. Check a single occurrence per match. Delay account, season and calendar reads separately. Verify a consistent placeholder, no invented status, one loading announcement, reduced motion and return to the same selection.

### Official standings and participant reads

Compare the Pool list and Team participation from loading to results. Check official order, ties, a two-digit rank beside the crest, an unlinked row and a participant without a published row. The Team marker preserves rank alignment. Verify the full accessible team name, wrapping J/G/P and “Pts” under the value. Compare non-publication, empty, declared unavailable and technical failure (A19).

### Participation titles

Verify the labels for an available or missing division and season through the participant view. Open a long, wrapping pool name at enlarged text size and return to the same standings. Check the neutral link, its full touch target and the exact pool destination.

### Sporting surfaces

- In Club Infos check website, email and phone in order, wrapping values and chevrons only on actionable rows. A failed handoff keeps Infos usable. Missing contacts yield one passive message after success. A permitted point shows a passive preview and “Ouvrir la carte”. Verify address alone and no location section when both are missing.
- In [Club Teams](../003-shared-quality/quickstart.md#sporting-rows), select another season. Its label appears once above the list. Open a team and return to the same season and position.
- Compare neutral Club and division gradients, active tabs and badges across appearances. Check contrast and stable press colors. An unreadable contribution ribbon falls back to the primary without changing the saved palette.

### Participant map checks

Compare the selected team with its standings row. On Map, verify the same rank over the lower left of the crest, plain points and the grouped record. With large text and a missing crest, check the full name, Close and “Voir l’équipe”. Try a missing loss count and confirm no proportion is invented. Return from the exact team to the retained scene. A failed refresh preserves selection on recovery. Removing and restoring a team’s location restores its marker without reopening its card.

### Compact sporting headers

1. Scroll Club Infos partway. From Teams, dismiss then change the season. Teams and both calendars reset together. Infos keeps its position. Check the current season’s team count, including zero. Fail Teams and both calendars separately. Keep the selector usable through retry and hide stale rows and counts. No available seasons means no selector. Open Team on Upcoming, follow “Le club” and return. Without a club the link leaves no gap.
2. Fail the second participation’s standings. Open its exact Pool from the retained link. Partly fold Standings, switch to Map, then return. Check full collapse on Map and restoration on Standings. Back restores participation, then Club season and position.
3. Alternate scrolled and untouched tabs. Jump from first to last, swipe one at a time and cancel a swipe. Check a single centered identity, direct transition, each scene's own position, opaque pinned controls, sticky dates and reduced motion.
4. At 320 points with enlarged text, check distinguishing final words, badge wrapping, compact accessible names, missing artwork and permitted locality. Verify guest invitations, edit rights, follow and unfollow without losing the tab, and independent count failure. Club has no follow action.

### Match recap and missing facts

- Compare upcoming, provisional, unconfirmed, final and unavailable states. At the top, check the time or overall result, including zero, a missing total and exact special notation. Keep time out of the summary date when it occupies the center. Check each Team link, then the Pool name above its division in “Informations”. Match the badge color to the summary.
- Scroll a final 3–0 past the score and sets, then return. Check the transition from “Terminé” to the compact division score between ordered logos and back. Sets scroll away. Repeat with partial, provisional and notation-only results, reduced motion and enlarged text. Check the accessible names, full status and published totals. Verify Back and permitted actions. Pull to refresh and check the division tint above the summary.
- Compare YouTube, Twitch and Facebook links with an unrecognized professional address. Check the mark, background color, spoken provider hint and exact opening target. Compare the rim with Team and Pool, the empty curve with Club and the gradient with and without Report. Scroll halfway in both directions and check that both crests stay whole.
- Check every set count from zero to five. Include 320 dp at 140% text, where three columns may fit but the fourth set needs a second row. At 200%, compare the full team names and score with the originating calendar link’s accessible label. Check the centered qualification and ellipsis on a long name. Verify team order, four as two pairs and five as three then two when two rows suffice. Missing sets or stream actions leave no gap. Run [F08 role checks](../010-live-contributions-moderation/quickstart.md#reads-and-mobile) on the same Match.

### Sporting recovery and match rereads

Compare refusal and network failure. Fail the common detail, a single tab and the mandatory ownership read separately. Verify Back, sibling access where applicable and scoped Retry without command replay. On Match, verify focus, foreground and manual rereads, including withdrawal of restricted details.

### Match document cases

Check all three document kinds before and after a confirmed result, including withdrawal. While a scoresheet is open, withdraw the definitive result and keep all references. Check that the reader closes, its file is released and only the information sheet remains available. Verify opening, scrolling, zoom, failure, Retry, Close, interruption and temporary-file cleanup. Missing references grant no action. Return to the same Match.

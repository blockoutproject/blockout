# Quickstart: Verify in-app announcements

## Prerequisites and commands

Use the [local setup](../../README.md#local-development) with Node 24, npm 12, Temurin 25 and Docker. Run from the repository root. For a planning-only change run the formatting and diff checks. Once the [contract](contracts/README.md) and consumers exist, regenerate from clean sources and run the complete sequence.

```sh
npm ci --no-audit --no-fund
npm run format:check
npm run lint:contracts
npm run generate
npx nx run backend:test
npx nx run mobile:test
npm run verify
git diff --check
```

Start the [local database](../../README.md#local-postgresql), migrate, then run the [backend and mobile](../../README.md#application-processes). Use fictional accounts and synthetic content. Give only the designated operator `announcements.manage` through the [owner-controlled grant procedure](../013-administration-app-configuration/data-model.md#permissions-and-locking). Use a controlled server clock for date-boundary tests. Use the existing S3 double in integration tests. A native round trip with real storage needs the authorized isolated bucket and region from the [backend example](../../apps/backend/.env.example). Keep provider effects controlled.

## Contracts, data and access

1. Follow [F13 contract verification](../003-shared-quality/quickstart.md#contract-boundary). Exercise generated Spring bindings and mobile validation for current content, confirmed absence, malformed and additive responses, JSON plus repeated image parts, binary downloads and 204 results. Verify an older client can read the extended account and that a missing grant means no access.
2. Run [F13 schema and image checks](../003-shared-quality/quickstart.md#data-and-schema) from empty and from the deployed baseline with synthetic data. Apply twice. Verify one empty draft slot, retained data and no seeded privilege. Rehearse a failed migration, concurrent readers and rollback or uncertain commit during multi-file changes.
3. Compare a guest, ordinary account, unrelated operator and authorized operator via direct HTTP requests and routes. Revoke the grant during editing, replace the account and deliver an old response. No unauthorized content, results, media or mutation may survive. Verify maintenance, explicit personal bypass and required update separately.

## Editorial workflow

1. Save five images without text. Resume, attempt a sixth, reorder portrait and landscape images with individual text, switch to common wording and preview. Verify first-image framing, preserved associations and zero public effects. Try text alone, invalid links, an unavailable but valid site, blank text, missing dates, corrupt files and the 5 MiB file and 26 MiB request boundaries.
2. Exercise the [June schedule](spec.md#user-story-1---prepare-publish-or-schedule-an-announcement-priority-p1), including June 14 with no active message. Repeat across both Paris clock changes. Test an adjacent period, two overlapping writes into an empty calendar, cancellation at midnight and a move to today. Cancel the replacement prompt, then change the active target between confirmation and save. In both cases the replacement must leave the calendar and draft intact.
3. Save a separate draft, correct a live link, edit a future message and cancel another. Verify the draft survives. Reject a stale withdrawal after replacement. Lose the response to a write, fail the verification read, then retry the read. Keep input during uncertainty and verify no duplicate command.
4. Replace and withdraw two publications on one day. Check newest-first ordering, a month-spanning entry and history pagination with a failed next page. Confirm actual periods, latest covers, retained final objects and removal of discarded files. Old public URLs cannot fetch ended or superseded content.

## Reader and results

1. After finishing discovery on a fresh installation, cold start with a ready unseen publication. Compare member Home and initial guest continuation to Search. Dismiss, relaunch, change accounts and revisit via the badge. Only the first eligible entry opens automatically. Repeat with voluntary viewing first. In separate runs, check both arrival orders for the consent form and the card. They must never overlap.
2. Try discovery, explicit sign-in, a direct match link, a notification tap, a competing native prompt, background return, unresolved local state, a slow response and expiry before presentation. Entry remains immediate. No late interruption occurs. Return a late successful response while the screen stays idle and check that only the badge appears. Publish after a confirmed empty response and check the next ordinary refresh. Test withdrawal during guest choice and a stale badge against a replacement.
3. Display once automatically, swipe, reopen voluntarily, fail one link opening and retry successfully. Expect **one automatic display, one voluntary opening and two clicks**. Returning from the external app and previewing add nothing. Correct the link or end the publication while open. Verify the displayed link and original attribution until dismissal. Drop a count request and check immediate navigation without replay.
4. For a free reader after automatic display, verify nine eligible navigations without an interstitial opportunity and the next opportunities on ten and twenty even after a miss. Voluntary opening and foreground return preserve the interval. Cold restart clears it. Paid Pro, gifted Pro and unresolved rights allow the same announcement without navigation interstitials.

## Native and release checks

Apply the [F13 native scope](../003-shared-quality/quickstart.md#native-ui-and-approved-design) on iOS and Android. Check both themes, narrow screens, large text, reduced motion, focus, long captions, failed media and immediate dismissal. Check the first-image frame after reordering, the fixed badge, return to the same scroll position, keyboard access and preservation of the underlying route. Test an app-associated HTTPS link and a browser destination on real native clients. Verify the support form receives only the known public target and ordinary support context.

Before sponsored release, confirm visible disclosure and sponsor on every slide, immediate dismissal, guest reporting, audience suitability and automatic presentation against [Apple 2.5.18](https://developer.apple.com/app-store/review/guidelines/#software-requirements) and [Google Play's ads policy](https://support.google.com/googleplay/android-developer/answer/9857753?hl=en). Reconcile the [Pro commitment](../006-pro-subscriptions/spec.md#assumptions-and-dependencies) with existing subscribers, store listings, the actual RevenueCat paywall and published terms and privacy disclosures. Verify the scoped benefit in the banner, its accessibility label and static fallback. Resolve any conflict before releasing sponsored content.

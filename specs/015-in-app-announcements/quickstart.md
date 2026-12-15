# Quickstart: Verify in-app announcements

## Prerequisites and commands

Use the [local setup](../../README.md#local-development) and run commands from the repository root. For documentation, check formatting and the diff. During implementation, use [focused checks](../../README.md#verification) for the changed boundary. After changing generators or multipart handling, regenerate from clean sources and exercise the existing support client against Spring.

```sh
npm run generate
BLOCKOUT_SUPPORT_CONSUMERS_TEST=true npx nx run backend:test --skip-nx-cache
```

For integrated verification, run the repository suite once.

```sh
npm run verify
git diff --check
```

Start the [local database](../../README.md#local-postgresql), migrate, then run the [backend and mobile](../../README.md#application-processes). Use fictional accounts and synthetic content. Give only the designated operator `announcements.manage` through the [owner-controlled grant procedure](../013-administration-app-configuration/data-model.md#permissions-and-locking). Use a controlled server clock for date-boundary tests. Use the existing S3 double in integration tests. A native round trip with real storage needs the authorized isolated bucket and region from the [backend example](../../apps/backend/.env.example). Keep provider effects controlled.

## Contracts, data and access

1. Follow [F13 contract verification](../003-shared-quality/quickstart.md#contract-boundary). Exercise generated Spring bindings and mobile validation for current content, confirmed absence, malformed and additive responses, JSON plus repeated image parts, binary downloads and 204 results. Verify an older client can read the extended account and that a missing grant means no access.
2. Run [F13 schema checks](../003-shared-quality/quickstart.md#data-and-schema) from empty and from the deployed baseline with synthetic data. Apply twice. Verify one empty draft slot, retained data and no seeded privilege. Reuse [multipart limits](../../apps/backend/src/test/java/com/blockout/backend/support/api/SupportMultipartIntegrationTest.java) and [image lifecycle tests](../../apps/backend/src/test/java/com/blockout/backend/shared/image/ImageObjectsTest.java) for shared behavior.
3. Compare a guest, ordinary account, unrelated operator and authorized operator via direct HTTP requests and routes. Revoke the grant during editing. Verify the next protected operation is refused and private content, previews and results disappear on refusal. Replace the account and deliver an old response. It must not restore private data. Verify maintenance, explicit personal bypass and required update separately.

## Editorial workflow

1. Save five images without titles or supporting text. Resume, attempt a sixth, mix retained and new images, reorder portrait and landscape images with their titles and optional text, switch to shared wording and preview. Verify first-image framing, preserved associations and an inactive preview button with zero public effects. Publish a title alone. Reject blank shared or individual titles even with supporting text on publish, schedule and correction. Try invalid links, an unavailable but valid site and missing dates. Fail the second file in a batch and verify the previously saved draft and images remain intact.
2. Exercise the [June schedule](spec.md#user-story-1---prepare-publish-or-schedule-an-announcement-priority-p1), including June 14 with no active message. Repeat across both Paris clock changes. Test adjacent periods, cancellation at midnight and a scheduled edit within its own period. Submit two overlapping periods concurrently to an empty calendar. Expect one success and one 409. For both a draft and a scheduled start moved to today, check future conflicts before prompting. Cancel replacement, then change the active target between confirmation and save. Neither attempt changes the calendar or draft. A valid confirmation replaces only the expected publication.
3. Save a separate draft, correct a live link, edit a future message and cancel another. Verify the draft survives. Reject a stale withdrawal after replacement. Lose a save response. Expect one ordinary error, retained input and images, and manual resubmission without a prior read. Refresh the overview and verify no write is replayed. Fail a refresh after a successful save. Only the read fails.
4. Compare live, scheduled and ended summaries with portrait, landscape and no images. Reorder individually titled images and check the new first title and cover together. Verify the operator list needs no detail read before selection. Fail a cover request and check that titles, dates, preview actions and results remain usable at narrow widths and large text sizes.
5. Replace and withdraw two publications on one day. Check newest-first ordering, a month-spanning entry and history pagination with a failed next page. Confirm actual periods, final shared or first image titles, latest covers, retained final objects and removal of discarded files. Old public URLs cannot fetch ended or superseded content.
6. Save, reopen and edit with a missing or blank button label. The field stays empty. Without a link expect “Compris” and no arrow. Add a link and expect “En savoir plus” and an arrow. Remove it and check the first default returns. Repeat with a custom label, including an explicit label equal to a default. It must survive link changes until cleared.

## Reader and results

1. On a normal cold start after discovery, compare member Home and guest continuation to Search with a ready unseen publication. For a known guest, verify one read at continuation. Dismiss, relaunch, change accounts and revisit via the badge. Only the first eligible entry opens automatically. Repeat with voluntary viewing first. In separate runs, check both arrival orders for the consent form and the card. They must never overlap.
2. Try discovery, explicit sign-in, a direct match link, a notification tap, a notification permission prompt, background return, unresolved local state and expiry before presentation. Entry remains immediate. A late success updates only the badge. Check withdrawal during guest choice, publication after an empty result and replacement behind a stale badge. Fail a background check and keep Home or Search usable. Fail a tap, retry in place and verify that only the fresh publication opens.
3. Display once automatically, change images, dismiss, reopen voluntarily, fail one link opening, check the error inside the modal and retry successfully. Expect **one automatic display, one voluntary opening and two clicks**. Returning from the external app and previewing add nothing. Correct the link or end the publication while open. Verify the displayed link and original attribution until dismissal. Drop a count request and verify immediate navigation without feedback or replay.
4. For a free reader after automatic display, verify nine eligible navigations without an interstitial opportunity and the next opportunities on ten and twenty even after a miss. Voluntary opening and foreground return preserve the interval. Cold restart clears it. Paid Pro, gifted Pro and unresolved rights allow the same announcement without navigation interstitials.
5. Dismiss using the close control, an outside tap, system back, a card swipe in each direction and the common button without a link. Verify no external handoff or click and return to the same position. Horizontal swipes over gallery images navigate first. Scroll long content without dismissing. With a link, check that only a deliberate button press opens it.

## Native and release checks

Apply the [F13 native scope](../003-shared-quality/quickstart.md#native-ui-and-approved-design) on iOS and Android. Check both themes, narrow screens, large text, reduced motion, focus, long captions, failed media and immediate dismissal. Check uncropped images in the first image’s frame after reordering. Exercise animated gallery arrows beside a short title and on a separate row when space runs out. Repeat with reduced motion. Check the fixed badge, return to the same scroll position, keyboard access and preservation of the underlying route. Test an app-associated HTTPS link and a browser destination on real native clients. For both sponsored and unsponsored announcements, check that the reader has no report action. Dismiss without following the link. Open general support from Search as a guest and Home as a member. Verify ordinary screen context with no announcement type, identifier or viewing history.

Before sponsored release, confirm visible disclosure and sponsor on every slide, immediate dismissal, audience suitability and automatic presentation against [Apple 2.5.18](https://developer.apple.com/app-store/review/guidelines/#software-requirements) and [Google Play's ads policy](https://support.google.com/googleplay/android-developer/answer/9857753?hl=en). Check whether both general support routes let readers report inappropriate or age-inappropriate ads as required by Apple. Resolve any gap before sponsored use. Reconcile the [Pro commitment](../006-pro-subscriptions/spec.md#assumptions-and-dependencies) with existing subscribers, store listings, the actual RevenueCat paywall and published terms and privacy disclosures. Verify the scoped benefit in the banner, its accessibility label and static fallback. Resolve any conflict before releasing sponsored content.

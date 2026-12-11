# Quickstart: Verify in-app announcements

Use this guide once the [F15 plan](plan.md) is implemented. The [specification](spec.md) owns the acceptance scenarios and the [data model](data-model.md) owns publication and receipt state.

## Local setup and contract checks

Follow the [repository setup](../../README.md#local-development) to install dependencies, start disposable PostgreSQL, apply Liquibase with the migration role and run the backend with the application role. Use synthetic operator, ordinary account and guest fixtures with a known match. Use the existing `InMemoryS3` test configuration with synthetic image bytes for integration tests. A native run against the local backend needs the [isolated private image bucket setup](../../apps/backend/.env.example) if exercising uploads outside that test harness.

Run the existing contract and consumer checks from the repository root.

```sh
npm run lint:contracts
npx nx run backend:generate
npx nx run mobile:generate
npx nx run backend:test
npx nx run mobile:test
git diff --check
```

The generation targets bundle OpenAPI first. Run the [repository verification](../../README.md#verification) for the final candidate.

## Administration and published reads

- Preview a carousel and banner with an authorized operator while an existing publication is live. Check that the ordinary read exposes only published content. Settings reads and publication commands are denied to guests, ordinary accounts and revoked operators. Verify that an operator with only the announcement grant can reach the editor and that ordinary media follows F12 admission, including authenticated bypass. Draft media exists only in the mounted editor.
- Exercise image order, JPEG and PNG validation, and the 5 MiB per-image and 25 MiB aggregate limits with synthetic files. Confirm that a refused upload or failed publish keeps both the last accepted publication and the mounted form draft.
- Publish both formats, then replace and withdraw each independently. Exercise a stale concurrent publish or withdrawal, a failed image write and a database rollback. Confirm that the last accepted state remains intact on failure. A conflict requires refreshing the current slot before the operator confirms a replacement. A failed or lost response leaves the draft available for a manual retry.
- Move the test clock across expiry. A fresh ordinary read excludes expired or withdrawn content and returns the other still-active format. An explicit republication creates a new publication identifier.

## Native entry and presentation

Use compatible iOS and Android clients and the [F13 native checks](../003-shared-quality/quickstart.md#native-ui-and-approved-design).

- Open normally as a signed-in user and as a guest. Check Home or main Search, dismissal back to the same context and a single fresh read serving both formats. With controlled native callbacks, confirm that only `Modal.onShow` records the publication identifier in `AsyncStorage`. Exercise an interrupted or failed write and confirm that the same launch retains the in-memory receipt. Relaunch and switch accounts on the same installation, then publish a new card and repeat on a fresh installation.
- Open a match from both an app link and a notification, with the process stopped and with the app running. Check that the match has priority, that a suppressed card stays unseen and that closing a match never triggers the pending card. A card already shown before a warm match opening closes and stays seen. A presentation callback arriving after invalidation cannot turn the skipped card into a receipt. Distinguish controlled notification-response tests from real provider delivery under the [F07 physical push checks](../011-notifications-delivery/quickstart.md#physical-push-preparation).
- Delay or fail the shared read, remove artwork and try an unavailable action. Navigation remains usable and a response after leaving the entry screen or starting a search never opens a card. Retain the banner in the scrolling content independently of card dismissal. Check the banner after returning from a direct match to the entry screen. Check both tones, one on-demand traversal of overflowing text with pause and resume, and removal on the next successful read or known expiry.
- Check a single image and an ordered carousel with mixed image proportions. Verify the common frame, overlaid current-page indicator, shared or per-image footer text, and paging in both directions through the first and last pages. Check VoiceOver or TalkBack navigation without swiping. Confirm that the active image's text alternative is announced and off-screen pages do not receive focus. Check enlarged text while paging from a short footer to a longer one. The frame keeps its size and the close control remains reachable. Exercise light and dark appearance and reduced motion.

Record the platform, build and observed result for each native check. Record provider checks separately where the test environment does not cover them.

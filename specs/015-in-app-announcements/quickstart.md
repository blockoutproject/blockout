# Quickstart: Verify in-app announcements

Use this guide once the [F15 plan](plan.md) is implemented. The [specification](spec.md) owns the acceptance scenarios and the [data model](data-model.md) owns publication and receipt state.

## Local setup and contract checks

Follow the [repository setup](../../README.md#local-development) to install dependencies, start disposable PostgreSQL, apply Liquibase with the migration role and run the backend with the application role. Establish a synthetic operator and ordinary account and use a known test match. Grant only `announcements.manage` to the operator using the [F12 local assignment procedure](../013-administration-app-configuration/plan.md#responsibilities-and-authorization). Use a guest session for public entry. Use the existing `InMemoryS3` test configuration with synthetic image bytes for integration tests. A native run against the local backend needs the [isolated private image bucket setup](../../apps/backend/.env.example) if exercising uploads outside that test harness.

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

- Preview a carousel and banner while a publication is live. Check that ordinary reads expose published content only. Deny settings reads and commands to guests, ordinary accounts and revoked operators. During maintenance, verify settings access and commands with only the announcement grant. Verify maintenance refusal and explicit bypass for both ordinary reads, including the binary media route.
- Exercise a zero-file banner, seven ordered images under the combined cap, invalid file counts and the JPEG/PNG and byte limits through the generated bindings and native upload. Check inline field validation and retention of prepared images after a rejected command.
- Replace and withdraw each format independently on disposable PostgreSQL. Exercise concurrent commands, an S3 upload failure and a database rollback. Verify that a stale command preserves the accepted publication. Exercise a failed settings read and Retry with the mounted draft intact. Exercise a failed or lost write response and confirm that another write requires explicit submission.
- Move the test clock across expiry. A fresh ordinary read excludes expired or withdrawn content and returns the other still-active format. A deliberate republication creates a new publication identifier.

## Component regression checks

Exercise a modal presentation callback after a direct match cancels its candidate. The skipped publication stays unseen. Simulate a failed marker write after presentation and confirm that the same launch does not reopen the card. Verify page actions and text alternatives under the shared F13 scope.

## Native entry and presentation

Use compatible iOS and Android clients and the [F13 native checks](../003-shared-quality/quickstart.md#native-ui-and-approved-design).

- Open normally as a signed-in user and as a guest. Check Home or main Search, dismissal to the same context, relaunch and account switching on the same installation. Check the next publication and a fresh installation.
- Open a match from an app link and a notification, both from a stopped process and while the app is running. Check that the match takes priority, that a skipped card remains eligible for a later ordinary launch, that a previously shown card stays seen and that returning from the match opens no card. Distinguish controlled notification responses from real provider delivery under the [F07 physical push checks](../011-notifications-delivery/quickstart.md#physical-push-preparation).
- Delay or fail the shared read, remove artwork and try an unavailable action. Exercise a sporting destination, the existing Pro entry and an external HTTPS action. Verify usable navigation, preserved page order and quiet omission when content is unavailable. Check that leaving the entry context or starting a search prevents a late card. Verify both banner tones, one on-demand pass with pause and resume, coexistence with a dismissed card and availability after returning from a direct match. Check removal at the next applicable read, entry or foreground event.
- Check a single image and a carousel with mixed proportions. Verify the common frame, overlaid current-page indicator, shared or per-image footer text and paging in both directions. Check light and dark appearance, enlarged text, reachable controls and reduced motion. With enlarged text, change from a page with no footer text to one with several lines. The media frame keeps its size and Close stays reachable.

Record the platform, build and observed result for each native check. Record provider checks separately where the test environment does not cover them.

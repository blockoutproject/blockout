# Implementation Plan: In-app announcements

**Branch**: `docs/profile-access-plan` | **Date**: 2026-12-13 | **Spec**: [In-app announcements](spec.md)

**Input**: [In-app announcements](spec.md).

## Summary

Let an authorized operator prepare one shared draft, schedule several messages and check what readers see. The existing backend selects at most one publication from its Paris dates. The mobile app shows each publication automatically once per installation and lets readers return through the Profile header. Store only aggregate results per publication.

- **Operators** use one editor under Profile for drafting, scheduling and corrections. Confirm a nonblank shared title or a title for every individually worded image. Supporting text is optional. Preview uses the public card and disables activation without dimming the button. Keep edit and removal controls on the overview. Use the same summary for live, scheduled and ended publications. Show the first live image or the private cover from the scheduled or historical summary. Render the schedule with the shared virtualized list and load details only on selection. Use the displayed schedule for replacement prompts. The server enforces the [calendar rules](data-model.md#calendar) in one transaction. Follow [shared form recovery](../003-shared-quality/plan.md#frontend-form-conventions) for failed saves.
- **Profile** owns the only voluntary entry. Mount `useAnnouncementEntry` on the overview for both guests and members. Remove the audience-to-host switch and both Home and Search consumers in the same change. The existing `AnnouncementProvider` retains installation, foreground and ordinary access checks independently of Profile focus. When a document or support covers the current screen, use the [root navigator’s active routes](https://docs.expo.dev/versions/v58.0.0/sdk/router/#userootnavigationstate) to identify the underlying journey. Do not store a second navigation history. Keep discovery, sign-in and restricted access excluded. Derive visibility from the known active publication, expire it at its known end and keep it through transient check failures. A tap rechecks availability. Ignore a late voluntary opening after departure. Keep the shortcut after reading and allow in-place retry. No account read or edit grant gates this action.
- **Readers** can navigate immediately. Keep one [reader](research.md#startup-and-voluntary-reading) above ordinary navigation. Evaluate each ordinary check, including a foreground return, against the installation’s last automatic display. Show the card over the current destination before optional startup prompts. The private preview and Pro paywall retain the [native modal visibility signal](../../apps/mobile/src/shared/native/content-modal.ts). The document is now a stack route, so remove its modal signal. It can be reported while an announcement preview cannot. While covered by a document or [support confirmation and visit](../012-reports-feature-suggestions/plan.md#access-and-presentation), defer display and its event. When free, use the still-current result once without a new read just for closing. Expose actual reader and preview visibility to the gesture owner, independently of startup priority. Freeze the visible content until dismissal. Use a compact header and a common medium inset for the byline, frame, copy and button. Keep the image gap outside the wrapping heading row. Group title and supporting text more closely, allowing room for gallery touch targets. Keep the full close target. Use [native paging](https://reactnative.dev/docs/0.88/scrollview#pagingenabled) across the measured card width. Apply the height cap to the centered frame and share its insets with gesture arbitration. Keep the animated scrim behind the card inside the [transparent modal](https://reactnative.dev/docs/0.88/modal#backdropcolor). In the reader and preview, keep the shared skeleton and native indicator until display or failure. Prepare the first public image after confirmation. Start one image ahead when open. Apply the [return and cache rules](research.md#presentation-and-recovery). Keep visited images mounted while the gallery is open. Keep the common button below the scrolling content and resolve it from the displayed link and any custom label. Without a link, the button dismisses the card without counting a click. Count each accepted link press before native handoff, even on failure. Automatic display starts the F11 interval. Voluntary opening and link presses leave it unchanged.
- **Delivery** follows the [schema lifecycle](../003-shared-quality/plan.md#runtime-data-and-consistency). Apply the additive migration and deploy the compatible backend before the mobile release. Use the existing image bucket, region and owner-managed grants. Verify subscriber commitments and store presentation before enabling sponsored content under [F11 FR-038](../004-advertising-privacy-legal/spec.md#entitlements-and-advertising-choices).

## Technical Context

**Language/Version**: Java 25 with Spring Boot 4.1.1 and TypeScript 6 with Expo SDK 58 and React Native 0.88, following the [F13 baseline](../003-shared-quality/plan.md#technical-context).

**Primary Dependencies**: Spring MVC, Spring Data JPA, Liquibase, the existing S3 adapter, Expo Router, TanStack Query, React Hook Form, Zod, Expo ImagePicker, ImageManipulator and Image. Use the existing OpenAPI 3.0.4, Redocly, OpenAPI Generator and Orval pipeline.

**Storage**: PostgreSQL for publication periods, ordered content, image references and totals. Transfer image bytes through private S3 outside the editorial transaction. Apply the [file ownership rules](data-model.md#consistency-and-files) under the draft lock. AsyncStorage for the last publication ID shown automatically on this installation.

**Testing**: JUnit, Spring MVC, Testcontainers PostgreSQL and the existing S3 test double. Jest Expo and React Native Testing Library for mobile. Verify native and provider behavior at their actual boundaries using the [quickstart](quickstart.md).

**Target Platform**: Existing Linux backend and native iOS and Android clients.

**Project Type**: Mobile app and modular backend.

**Performance Goals**: Keep announcements off the startup critical path. Read current wording and image metadata separately from image bytes. Load history in pages. Never poll for activation.

**Constraints**: Ordinary access gates apply to readers and operators. The audience is fixed. No receipt ledger, viewer history, push delivery or automatic write replay. A missed count cannot block a reader.

**Scale/Scope**: One shared draft, multiple future publications, at most one active message, up to five images each and three totals per published message.

## Constitution Check

[Constitution 9.1.3](../../.specify/memory/constitution.md). The initial review established the following constraints. The post-design review found no exception to them.

- **I. Specification-led intent.** [F15](spec.md#functional-requirements) owns the publication lifecycle and viewing rules. Drafts can be incomplete. The five-image limit applies to drafts and confirmed content. The [editorial rules](data-model.md#editorial-content) govern titles, supporting text and the shared button.
- **II. Domain integrity.** [F12](../013-administration-app-configuration/plan.md#responsibilities-and-authorization) owns grants and admission, [F05](../005-accounts-identity/plan.md) the Profile entry and session, [F14](../014-v1-v2-transition/plan.md) discovery, [F10](../012-reports-feature-suggestions/plan.md) general support from Profile, [F11](../004-advertising-privacy-legal/plan.md#mediation-and-presentation) sponsorship and interstitial frequency, and [F09](../006-pro-subscriptions/plan.md) the Pro promise. F03 keeps its existing sporting navigation boundary.
- **III. Design review.** The maintainer approved the direction and final design for the reader and administration experience. On 2026-12-14 the maintainer confirmed the revised direction, final design and behavior for the centered reader, title and gallery navigation, dismissal, shared button and preview. The maintainer subsequently requested separate moving frames, a persistent footer button and a preview matching the reader. The maintainer approved the shared header direction and separately approved the final Profile-only megaphone for both audiences on 2026-12-21. The [F13 header review](../003-shared-quality/plan.md#constitution-check) retains the pearlescent rim. The maintainer approved a light satin finish on the pearlescent card with a bare close icon, a compact header and reduced image margins. The review also covers first-image framing, editing, schedule and history. Apply [F13 FR-034](../003-shared-quality/spec.md#functional-requirements) to shared controls, including solid white neutral buttons. On 2026-12-16 the maintainer confirmed [automatic display over the current screen](spec.md#session-2026-12-16) on every ordinary check, once per publication per installation. The same card serves automatic and voluntary reading. Keep detailed references private. Reopen only an affected design decision if native verification requires a material change.
- **IV. Contracts.** [Interface decisions](contracts/README.md) identify the backend provider, mobile consumers and canonical sources. Author and verify the mobile OpenAPI changes before dependent code. Generated projections stay outside Git.
- **V. Simplicity.** The [research](research.md) and [data model](data-model.md) use the current stack, one editorial transaction and one mobile reader. Use the existing optional fields for drafts and confirmed content. The app resolves the button label at display time. This revision needs no schema change, additional event, tracking or new service.

## Project Structure

### Documentation (this feature)

```text
specs/015-in-app-announcements/
├── spec.md
├── checklists/requirements.md
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/README.md
└── tasks.md
```

### Source Code (repository root)

```text
contracts/http/mobile/
├── openapi.yaml
├── announcements/
└── access/
apps/backend/src/
├── main/java/com/blockout/backend/announcements/
├── main/resources/db/changelog/
├── main/resources/META-INF/orm.xml
└── test/java/com/blockout/backend/announcements/
apps/mobile/src/
├── app/(ordinary)/administration/announcements/
├── features/announcements/
├── features/{access,accounts,advertising,pro,support}/
└── shared/
```

**Structure Decision**: Keep HTTP mapping, use cases, publication rules and persistence in the existing backend. Put reader and operator flows in one mobile feature with thin Expo Router routes. Reuse shared image handling, form feedback and navigation. The collector, sporting inbox and application access response are unchanged.

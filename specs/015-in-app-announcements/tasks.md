---
description: "Implementation tasks for in-app announcements"
---

# Tasks: In-app announcements

**Input**: [spec.md](spec.md), [plan.md](plan.md), [research.md](research.md), [data-model.md](data-model.md), [contracts/README.md](contracts/README.md) and [quickstart.md](quickstart.md).

**Prerequisites**: The [approved scope](plan.md#constitution-check), [constitution](../../.specify/memory/constitution.md) and [repository setup](../../README.md#local-development).

**Tests**: Use the independent tests and acceptance scenarios in the specification. Exercise each changed boundary with the corresponding [quickstart](quickstart.md) checks. Keep fixtures synthetic and qualify native and provider behavior at the actual boundary.

**Organization**: Three P1 stories in specification order, then the P2 history and results story. Preview and public reading share one card.

## Format: `[ID] [P?] [Story] Description`

- **[P]** marks work on different files that can proceed together after its prerequisites.
- **[USn]** identifies a story in the [specification](spec.md#user-scenarios--testing). Shared tasks have no story label.

## Path Conventions

- Paths start at the repository root. The mobile contract starts at `contracts/http/mobile/openapi.yaml`. Generated files stay outside Git.
- Java sources start at `apps/backend/src/main/java/com/blockout/backend/` with corresponding tests under `apps/backend/src/test/java/com/blockout/backend/`.
- Expo Router entries live in `apps/mobile/src/app/`. Mobile features and their tests live in `apps/mobile/src/features/`.

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Establish the wire contract and the compatibility baseline before changing consumers.

- [x] T001 Extend `contracts/http/mobile/access/schemas.yaml` with the [optional account permission](contracts/README.md#shared-consumers). Before regeneration, verify the old reader with the additive case in `apps/mobile/src/features/access/__tests__/access-contract.test.ts`. Preserve the public access response.
- [x] T002 Author the [operator and reader operations](contracts/README.md) in `contracts/http/mobile/announcements/paths.yaml` and `contracts/http/mobile/announcements/schemas.yaml`. Define the 409 schedule conflict in `contracts/http/mobile/announcements/problems.yaml`. Register the operations in `contracts/http/mobile/openapi.yaml`. Use separate Spring tags for publishing and operator reads, public reads and events, edits and removals, and history.
- [x] T003 Lint and bundle the updated mobile contract with `npm run bundle:contracts`.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Make the generated interfaces, storage and media handling available to the stories.

- [x] T004 [P] Move the repeated-file adapter from `apps/mobile/src/features/support/api/support-form-data.ts` to `apps/mobile/src/shared/api/repeated-image-form-data.ts`. In `apps/mobile/orval.config.ts` use it for F10 and the three F15 writes. Configure both image reads as blobs. Run the [generation and multipart checks](quickstart.md#prerequisites-and-commands). Compile both consumers and check that a missing grant gives no access. Exercise incomplete drafts, title-only and per-image content and optional `actionLabel` with and without `url` in `apps/mobile/src/features/announcements/__tests__/announcement-contract.test.ts`.
- [x] T005 [P] Append `apps/backend/src/main/resources/db/changelog/announcements.xml` to `apps/backend/src/main/resources/db/changelog/db.changelog-master.xml` for the [draft slot, publications, ordered media and indexes](data-model.md#consistency-and-files). Extend `apps/backend/src/test/java/com/blockout/backend/config/DatabaseConfigurationIntegrationTest.java` for the empty slot and absence of seeded grants. Exercise both [migration paths](../003-shared-quality/quickstart.md#restore-into-the-new-baseline).
- [x] T006 Map [data-model.md](data-model.md#editorial-content) fields `Draft.message`, `Draft.startDate` and `Draft.endDate` in `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/SharedDraftEntity.java` and `Announcement.id`, `Announcement.message`, `Announcement.startsAt`, `Announcement.endsAt`, `Announcement.automaticDisplays`, `Announcement.voluntaryOpenings` and `Announcement.linkClicks` in `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/AnnouncementEntity.java`. Share the [message mapping](../../apps/backend/src/main/resources/META-INF/orm.xml) between drafts and publications. Require a wording mode on publications. Support draft locking and period lookups. Keep counters out of editorial updates and validate mappings against the migrated schema.

**Checkpoint**: Generated consumers compile, the older reader tolerates the new field and the additive schema works with existing data.

---

## Phase 3: User Story 1 - Prepare, publish or schedule an announcement (Priority: P1) 🎯 MVP

**Goal**: An authorized operator can prepare a message, preview it, publish today and schedule more messages.

**Independent Test**: Resume a five-photo draft, reorder the images, preview both wording modes and publish. Run the [June schedule](spec.md#user-story-1---prepare-publish-or-schedule-an-announcement-priority-p1), including the gap and conflicting replacement. Verify the overview with and without permission.

### Implementation for User Story 1

- [x] T007 [P] [US1] Implement draft and publication validation in `apps/backend/src/main/java/com/blockout/backend/announcements/domain/Message.java` for [data-model.md](data-model.md#editorial-content) fields `Message.wordingMode`, `Message.title`, `Message.text`, `Message.sponsorName`, `Message.url`, `Message.actionLabel` and `Message.images`. Cover incomplete drafts, title alone, missing or blank required titles in both modes, optional supporting text and an unreachable valid link. Keep absent or blank labels unset and preserve explicit labels independently of the link.
- [x] T008 [P] [US1] Implement the [Paris calendar](data-model.md#calendar) in `apps/backend/src/main/java/com/blockout/backend/announcements/domain/PublicationPeriod.java`. Check the June example, both clock changes, adjacency and future conflicts before excluding a confirmed live replacement.
- [x] T009 [P] [US1] Map owned images in `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/OrderedImageEntity.java` for [data-model.md](data-model.md#editorial-content) fields `OrderedImage.id`, `OrderedImage.position`, `OrderedImage.objectKey`, `OrderedImage.mediaType`, `OrderedImage.width`, `OrderedImage.height`, `OrderedImage.title` and `OrderedImage.text`. Add the announcement namespace in `apps/backend/src/main/java/com/blockout/backend/shared/image/ImageObjects.java` and use the shared decoder and [file lifecycle](data-model.md#consistency-and-files) in `apps/backend/src/main/java/com/blockout/backend/announcements/application/AnnouncementImages.java`. Exercise retained IDs, a sixth image, a stale stage before transfer, a lost second upload acknowledgement, a rejected SQL write and concurrent save, grant withdrawal or publication replacement during transfer.
- [x] T010 [US1] Implement authorized draft reads, full saves and discard in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ManageDraft.java`. Add `announcements.manage` in `apps/backend/src/main/java/com/blockout/backend/access/domain/Permission.java` and project it in `apps/backend/src/main/java/com/blockout/backend/accounts/api/AccountApiMapper.java`. Check rights before processing, then lock the draft and recheck the original account with ActionAuthorization. Cover this write and its account capability in `apps/backend/src/test/java/com/blockout/backend/access/application/DirectAuthorizationIntegrationTest.java` and the stored grant in `apps/backend/src/test/java/com/blockout/backend/access/infrastructure/PermissionPersistenceIntegrationTest.java`.
- [x] T011 [US1] Implement `apps/backend/src/main/java/com/blockout/backend/announcements/application/PublishAnnouncement.java` using the same transaction order. Confirm the submitted snapshot and expected replacement at acceptance, transfer retained images and clear the draft together. In `apps/backend/src/test/java/com/blockout/backend/announcements/application/PublishAnnouncementIntegrationTest.java` verify a changed target, overlapping writes into an empty calendar and preservation on refusal.
- [x] T012 [US1] Serve the authorized overview, draft, publication, editable target read and private image operations in `apps/backend/src/main/java/com/blockout/backend/announcements/api/PublishingController.java`. Use one clock and snapshot for the overview. Exercise the generated bindings in `apps/backend/src/test/java/com/blockout/backend/announcements/api/PublishingIntegrationTest.java` for current permissions, successive saves to one draft, explicit bypass, refusal, mixed uploads and a successful read at the created resource location. Verify title validation and the label returned after saving and reopening. Distinguish the schedule conflict type from a stale replacement target.
- [x] T013 [P] [US1] Bind generated operator calls in `apps/mobile/src/features/announcements/api/administration.ts` to ordinary admission and the account query client. Load retained images as private blobs from the backend origin. Use [existing mutation and read recovery](research.md#one-operator-workflow) for invalidation, retained input and files, manual retry and withdrawal of private data on refusal or account change.
- [x] T014 [P] [US1] Share only the proportional preparation function from `apps/mobile/src/features/support/model/support-images.ts` through `apps/mobile/src/shared/images/prepare-image.ts`. In `apps/mobile/src/features/announcements/forms/announcement-images.tsx` combine retained and new files, preserve wording through reorder and remove, and release discarded local files. Verify F10 still prepares its own attachments.
- [x] T015 [P] [US1] Build the approved centered card in `apps/mobile/src/features/announcements/components/announcement-card.tsx`. Reuse shared controls and Expo Image with the [media cache rules](research.md#media). Preserve left alignment, [first-image framing and media fallback](data-model.md#editorial-content). Place animated gallery arrows beside the title or on a separate row and respect reduced motion. Page the frame across the full card width over the dimmed screen and retain its loading indicator until display or failure. Keep the [FR-004 button](spec.md#functional-requirements) below the scrolling content. Preview the same card with an inert button and no administrative controls or public effects.
- [x] T016 [US1] Compose the shared editor in `apps/mobile/src/features/announcements/forms/announcement-form.tsx` and its route in `apps/mobile/src/app/(ordinary)/administration/announcements/editor.tsx`. Support incomplete saves, discard, resume, shared or per-image titles, optional supporting text, sponsor, link, custom button label, dates and preview. Let operators edit the label without a link. Keep defaults out of form values. Preserve the mounted form, dirty-exit prompt and scroll position. Check future conflicts in the displayed schedule before prompting. Only include the live UUID after explicit confirmation. Block duplicate submission while sending the confirmed values.
- [x] T017 [US1] Open Annonces directly from `apps/mobile/src/features/access/components/administration-entry.tsx` only for an explicit grant, including an announcement-only operator. Keep maintenance access separate. Guard the ordinary routes in `apps/mobile/src/app/(ordinary)/administration/announcements/_layout.tsx`. Connect `apps/mobile/src/app/(ordinary)/administration/announcements/index.tsx` to `apps/mobile/src/features/announcements/screens/overview-screen.tsx` with live or empty state, audience, dates, upcoming items, one create or resume action and ordinary refresh. Verify direct entry, revocation during preview and account replacement.

**Checkpoint**: Verify the publishing calendar and operator access in SC-001. US4 covers access to history and results.

---

## Phase 4: User Story 2 - Read, dismiss and revisit an announcement (Priority: P1)

**Goal**: Readers see each active publication automatically once per installation, dismiss immediately and return voluntarily without losing their place.

**Independent Test**: Use a known live publication. Start on guest Search and member Home, then reopen from Profile for free, paid, gifted and unresolved rights. Exercise direct entry, slow reads, account changes, a failed link and the [navigation interval](quickstart.md#reader-and-results).

### Implementation for User Story 2

- [x] T018 [P] [US2] Select the active publication and its currently owned images in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ReadCurrentAnnouncement.java`. Project only [ordinary content](contracts/README.md#ordinary-reading). Check absence, future and ended rows, corrections and retired image references.
- [x] T019 [P] [US2] Implement atomic [data-model.md increments](data-model.md#reading-and-results) for `Announcement.automaticDisplays`, `Announcement.voluntaryOpenings` and `Announcement.linkClicks` in `apps/backend/src/main/java/com/blockout/backend/announcements/application/RecordAnnouncementEvent.java`. Check delayed presses against the original publication and indistinguishable responses for unknown or future IDs.
- [x] T020 [US2] Implement the three generated ordinary operations in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementReaderController.java`. Admit only their exact methods and paths anonymously in `apps/backend/src/main/java/com/blockout/backend/config/SecurityConfiguration.java`. Check maintenance, personal bypass, binary responses, empty current results, 204 events and isolation from private routes in `apps/backend/src/test/java/com/blockout/backend/announcements/api/AnnouncementReaderIntegrationTest.java`.
- [x] T021 [P] [US2] Use generated reads and events in `apps/mobile/src/features/announcements/api/reader.ts` with `apps/mobile/src/features/access/ordinary-request.ts`. Separate bypass reads from anonymous data. Use the current publication’s backend image references and the US1 card. Share the public cover read and reuse loaded images in memory. Invalidate availability on publication changes without refreshing it behind the editor. Keep counting failures silent and never queue a retry.
- [x] T022 [P] [US2] Connect automatic visibility and native interstitial opening to the same one-time interval start in `apps/mobile/src/features/advertising/interstitial-lifecycle.ts` and `apps/mobile/src/features/advertising/advertising-provider.tsx`. Coordinate presentation with `apps/mobile/src/features/advertising/advertising-privacy.ts` so optional startup prompts yield to the announcement and an existing form defers the card until dismissal. Keep consent information refresh independent. Verify misses, opportunities ten and twenty, voluntary access and cold restart.
- [x] T023 [P] [US2] Apply the [F09 benefit](../006-pro-subscriptions/plan.md) to visible, accessible and static copy in `apps/mobile/src/features/pro/components/pro-offer.tsx`. Check the no-price and reduced-motion cases in `apps/mobile/src/features/pro/__tests__/pro-offer-navigation.test.tsx`. Keep Pro and unresolved rights out of interstitials while preserving announcement access.
- [x] T024 [US2] Present the shared card in `apps/mobile/src/features/announcements/components/announcement-reader.tsx` with the opening snapshot. On first native visibility send the matching opening event once. Only automatic display updates the [installation marker](data-model.md#reading-and-results) and signals F11. Preserve the original content, button and ID through dismissal. Check the [dismissal and gallery cases](quickstart.md#reader-and-results) without losing scroll position. Verify no count on dismissal, a slide change, preview, failed presentation or return from a handoff.
- [x] T025 [US2] Let `apps/mobile/src/shared/native/use-native-handoff.ts` notify `apps/mobile/src/features/announcements/components/announcement-reader.tsx` of each accepted link press after the existing guard and before native opening. Count it even if opening fails. Without a link, dismiss without handoff or counting. Show failures inside the modal with retry and dismissal.
- [x] T026 [US2] Coordinate [automatic display](research.md#startup-and-voluntary-reading) above ordinary navigation in `apps/mobile/src/app/_layout.tsx` and `apps/mobile/src/features/announcements/announcement-provider.tsx`. Read the installation marker independently. Apply [FR-011 and FR-012](spec.md#functional-requirements) at startup, on later checks and on foreground return. Preserve eligibility across touches, navigation, an open preview, match document or Pro paywall, and temporary restrictions. Never delay navigation or wait for images.
- [x] T027 [US2] Keep the [FR-013 shortcut](spec.md#functional-requirements) in `apps/mobile/src/features/following/screens/personal-screen.tsx` and `apps/mobile/src/features/discovery/screens/search-screen.tsx` for members and guests respectively. Preserve support, the shortcut and scroll position through native transitions. Verify [delayed guest and member reads, foreground returns on other screens and voluntary viewing first](quickstart.md#reader-and-results), expiry and competing reads. Apply the [return and tap rules](research.md#presentation-and-recovery) and discard stale results [before opening](contracts/README.md#ordinary-reading). Exercise background failure without blocking the host, in-place retry on a failed tap and confirmed absence in `apps/mobile/src/features/announcements/__tests__/announcement-entry.test.tsx`.

- [x] T039 [P] [US2] Update `apps/mobile/src/features/announcements/announcement-provider.tsx` to derive ordinary access beneath support and the document reader from the active root stack. Replace the document’s modal signal with route visibility. Preserve the [data-model.md opening snapshot and automatic marker](data-model.md#reading-and-results) for [data-model.md `Announcement.id`](data-model.md#editorial-content). Exercise foreground return, deferral during confirmation and viewing, and one visible display without a dismissal read in `apps/mobile/src/features/announcements/__tests__/announcement-reader.test.tsx`.
- [x] T040 [US2] Replace T027’s audience-specific hosts with a single voluntary entry in `apps/mobile/src/features/accounts/screens/profile-screen.tsx`. Remove the host switch in `apps/mobile/src/features/announcements/announcement-provider.tsx` and both entries in `apps/mobile/src/features/following/screens/personal-screen.tsx` and `apps/mobile/src/features/discovery/screens/search-screen.tsx`. Preserve [data-model.md](data-model.md#editorial-content) identity and expiry for `Announcement.id` and `Announcement.endsAt`. Verify the rim, eligibility through account errors, stale tap rejection, retry, dismissal and no announcement context in `apps/mobile/src/features/announcements/__tests__/announcement-entry.test.tsx`.

**Checkpoint**: Validate SC-002 and SC-005. The controlled reading sequence produces events for SC-004 before the history UI exists.

---

## Phase 5: User Story 3 - Manage scheduled and live announcements (Priority: P1)

**Goal**: Operators can correct, reschedule, cancel or withdraw the intended announcement independently of the draft.

**Independent Test**: With a separate draft, one live and two future announcements, correct the live link, edit one schedule and cancel the other. Check the [lost-response and withdrawal cases](quickstart.md#editorial-workflow) and verify the next public consultation.

### Implementation for User Story 3

- [x] T028 [P] [US3] Implement stage-checked changes in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ManageAnnouncement.java`. Reuse US1 reads, authorization and [calendar transitions](data-model.md#calendar). Preserve the separate draft, original live start, identity, counts and final published images. Release cancelled files and dates.
- [x] T029 [P] [US3] Extend `apps/mobile/src/features/announcements/api/administration.ts` for the generated target reads, edits and stage-specific deletion. Refresh affected queries after acceptance. Exercise a lost acknowledgement and subsequent read failure independently, with no automatic resubmission or mandatory verification read.
- [x] T030 [US3] Expose the private update, cancellation and withdrawal operations in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementChangesController.java`. Check midnight transitions, stale targets, earlier click totals after link removal, overlapping extensions and replacement with `apps/backend/src/test/java/com/blockout/backend/announcements/api/AnnouncementChangesIntegrationTest.java`. Verify title requirements in both modes and preserve label choices across link edits. Verify cancellation produces no ended row.
- [x] T031 [US3] Keep future and live actions on the overview outside the preview. Connect edits in `apps/mobile/src/features/announcements/screens/overview-screen.tsx` to the same `apps/mobile/src/features/announcements/forms/announcement-form.tsx`. Preserve the original live start and distinguish cancellation from withdrawal. When moving a start to today, exclude the edited row and apply T016 before replacing the confirmed target. Verify manual recovery, independent draft state and no repeat opening after correction.

**Checkpoint**: Validate SC-003 with the same installation before and after the change. Earlier publications never resume.

---

## Phase 6: User Story 4 - Review past announcements and results (Priority: P2)

**Goal**: Operators can review live totals and find each ended publication once, with its final cover, actual period and totals.

**Independent Test**: Use a month-spanning publication and two ending on one day, including a title-only message. Check the order and separate totals. Compare preview, swipes, automatic display, voluntary opening and two deliberate link presses against SC-004.

### Implementation for User Story 4

- [x] T032 [P] [US4] Read authorized history in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ReadAnnouncementHistory.java` with the [history cursor and summary](contracts/README.md#operator-operations). Order by actual end and UUID, use the final shared or first image title as the label and expose only a final cover through the private image read in `apps/backend/src/main/java/com/blockout/backend/announcements/api/PublishingController.java`.
- [x] T033 [P] [US4] Bind the generated history query in `apps/mobile/src/features/announcements/api/administration.ts` and group all three totals under “Résultats” for each live or ended publication in `apps/mobile/src/features/announcements/components/announcement-results.tsx`. Show the first image in live, scheduled and historical summaries through `apps/mobile/src/features/announcements/components/announcement-summary.tsx`. Add live results to `apps/mobile/src/features/announcements/screens/overview-screen.tsx`. Keep an operator's own public viewing state independent.
- [x] T034 [US4] Serve history in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementHistoryController.java`. Expose the optional private first cover in scheduled summaries and verify its title and order after edits. Verify private access, retained final media, missing covers, same-day ordering and pagination. Check that removing a link preserves prior clicks and allows late counts in `apps/backend/src/test/java/com/blockout/backend/announcements/api/AnnouncementHistoryIntegrationTest.java`.
- [x] T035 [US4] Link the overview to `apps/mobile/src/app/(ordinary)/administration/announcements/history.tsx` and render summaries in `apps/mobile/src/features/announcements/screens/history-screen.tsx`. Preserve loaded rows on a failed next page. Exercise empty, retry, refresh, absent image and access withdrawal with the shared list behavior.

**Checkpoint**: Complete SC-001 by verifying private access to history, covers and results. Check the SC-004 counts and order.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Verify the integrated feature and distinguish local evidence from native and release checks.

- [x] T036 Follow `specs/015-in-app-announcements/quickstart.md` from clean generation through repository verification. Exercise the actual generated mobile calls against the local Spring endpoints, including mixed multipart uploads, images and 204 results. Verify all four acceptance journeys. Keep generated outputs out of Git.
- [ ] T037 Compare both journeys with the approved design on iOS and Android using the [native scope](../003-shared-quality/quickstart.md#native-ui-and-approved-design) and `specs/015-in-app-announcements/quickstart.md`. Verify a real upload and read with the authorized isolated bucket. Identify limits of the native and provider checks.
- [ ] T038 Apply the [sponsored release checks](quickstart.md#native-and-release-checks) under [F11 FR-038](../004-advertising-privacy-legal/spec.md#entitlements-and-advertising-choices). Check the existing general support route after dismissal for guests and members against store requirements for reporting inappropriate ads. Reconcile `apps/backend/src/main/resources/static/legals/terms.html`, disclosures and the actual paywall with the [Pro commitment](../006-pro-subscriptions/spec.md#assumptions-and-dependencies) before sponsored use.

---

## Dependencies & Execution Order

### Phase Dependencies

- Setup → Foundational → US1 → US2 → US3 → US4 → Polish is the proposed review order.
- Finish Setup before T004 and T005. T006 uses the migrated schema. Complete the foundation before story work. Apply the migration and deploy the compatible provider before mobile rollout.

### User Story Dependencies

- **US1** builds on the foundation. Its operator API and preview establish the first usable increment.
- **US2** consumes the publication records and card from US1. Known live content suffices to exercise the reader.
- **US3** reuses US1 editing and publication rules. The reader from US2 verifies corrections without another automatic display.
- **US4** uses US1 publication periods and US2 events. Prepared ended rows permit independent history checks. Verify cancellation and withdrawal together with US3 before final acceptance.

### Within Each User Story

- Exercise the relevant acceptance cases at the changed boundary. Keep domain rules before dependent writes, writes before controllers and generated operations before callers.
- Complete each story's independent check before accepting its increment. Run integrated checks after all four stories.

### Parallel Opportunities

T039 can run alongside [F10 T076 and T077](../012-reports-feature-suggestions/tasks.md#dependencies--execution-order). T040 follows T039 and F10 T081. Complete the Profile transfer together with F10 T082 before the integrated F10 T084 check. T037 and T038 retain their separate release scope.

T004 and T005 touch separate files. Run their checks in sequence when sharing a build directory. In US1 and US2, mobile work can use generated clients and synthetic responses until the API is ready.

---

## Parallel Example: User Story 1

```text
T007 Message validation | T008 Paris periods | T009 Image ownership
T013 Operator calls | T014 Image selection | T015 Preview card
```

## Parallel Example: User Story 2

```text
T018 Active content | T019 Event increments
T021 Reader calls | T022 Advertising lifecycle | T023 Pro copy
T039 Presentation | F10 T076 Sensor input | F10 T077 Origin mapping
```

## Parallel Example: User Story 3

```text
T028 Targeted changes | T029 Generated client operations
```

## Parallel Example: User Story 4

```text
T032 History reads | T033 Private results and queries
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

Complete T001–T017 and demonstrate publication and scheduling through the operator overview. The public reader and the remaining acceptance checks are still required for delivery.

### Incremental Delivery

Stack each review on its predecessor. Once that predecessor merges, target `main` and follow the [PR workflow](../../CONTRIBUTING.md#open-your-first-pull-request) to run `verify` before merging.

1. Contract, generation and migration (T001–T005).
2. Persistence and operator API for preparing and publishing (T006–T012).
3. Operator editor, preview and overview (T013–T017).
4. Public reads, images and aggregate events (T018–T020).
5. Mobile reading and navigation interval (T021–T027).
6. Live and scheduled changes (T028–T031).
7. Results, history and integrated verification (T032–T037).

### Parallel Team Strategy

Integrate changes to the common editor, overview and reader in story order. Reuse earlier checks while their boundaries remain unchanged.

---

## Notes

- Complete T038 before sponsored release. Record evidence and limits in the existing review.
- Use the existing owner-managed permission procedure and isolated services. Keep private design references and provider data outside Git.

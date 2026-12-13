---
description: "Implementation tasks for in-app announcements"
---

# Tasks: In-app announcements

**Input**: [spec.md](spec.md), [plan.md](plan.md), [research.md](research.md), [data-model.md](data-model.md), [contracts/README.md](contracts/README.md) and [quickstart.md](quickstart.md).

**Prerequisites**: The [approved scope](plan.md#constitution-check), [constitution](../../.specify/memory/constitution.md) and [repository setup](../../README.md#local-development).

**Tests**: Use the four independent tests and 24 acceptance scenarios in the specification. Exercise each changed boundary with the corresponding [quickstart](quickstart.md) checks. Keep fixtures synthetic and qualify native and provider behavior at the actual boundary.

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

- [ ] T001 Exercise the existing generated account reader in `apps/mobile/src/features/access/__tests__/access-contract.test.ts` with an additive announcement permission before regeneration. Use the same synthetic account without the grant for the updated reader.
- [ ] T002 Author the [operator and reader operations](contracts/README.md) in `contracts/http/mobile/announcements/paths.yaml` and `contracts/http/mobile/announcements/schemas.yaml`. Define the 409 schedule conflict in `contracts/http/mobile/announcements/problems.yaml`. Register the operations in `contracts/http/mobile/openapi.yaml`. Group operations by tag for separately implementable Spring interfaces (publishing and operator reads, public reading and events, edits and removals, history). Include operation-level bypass parameters, multipart inputs, binary responses and the agreed errors.
- [ ] T003 Extend `contracts/http/mobile/access/schemas.yaml` and `contracts/http/mobile/support/schemas.yaml` for the [shared consumers](contracts/README.md#shared-consumers). Keep the public access response unchanged. Lint and bundle the mobile root with `npm run bundle:contracts`.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Make the generated interfaces, storage and media handling available to the stories.

- [ ] T004 Move the concrete repeated-file adapter from `apps/mobile/src/features/support/api/support-form-data.ts` to `apps/mobile/src/shared/api/repeated-image-form-data.ts`. Configure F10 and the three F15 writes plus both blob reads in `apps/mobile/orval.config.ts`. Run `npm run generate`, compile both consumers and verify the updated account reader, multipart ordering, malformed and additive responses through the generated adapters. Run the existing F10 round trip with `BLOCKOUT_SUPPORT_CONSUMERS_TEST=true npx nx run backend:test --skip-nx-cache`.
- [ ] T005 Append `apps/backend/src/main/resources/db/changelog/announcements.xml` to `apps/backend/src/main/resources/db/changelog/db.changelog-master.xml` for the [draft slot, publications, ordered media and indexes](data-model.md#consistency-and-files). Extend `apps/backend/src/test/java/com/blockout/backend/config/DatabaseConfigurationIntegrationTest.java` for the empty slot and absence of seeded grants. Exercise both [migration paths](../003-shared-quality/quickstart.md#restore-into-the-new-baseline).
- [ ] T006 Map the [data-model.md records](data-model.md#editorial-content) in `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/SharedDraftEntity.java` and `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/AnnouncementEntity.java` for `Shared draft.message`, `Shared draft.start date`, `Shared draft.end date`, `Announcement.Public UUID`, `Announcement.message`, `Announcement.start instant`, `Announcement.exclusive end instant` and `Announcement.three nonnegative totals`. Support draft locking and period lookups with Spring Data repositories. Keep counters out of editorial updates and validate the mappings against migrated PostgreSQL.

**Checkpoint**: Generated consumers compile, the older reader tolerates the new field and the additive schema works with existing data.

---

## Phase 3: User Story 1 - Prepare, publish or schedule an announcement (Priority: P1) 🎯 MVP

**Goal**: An authorized operator can prepare a message, preview it, publish today and schedule more messages.

**Independent Test**: Resume a five-photo draft, reorder the images, preview both wording modes and publish. Run the [June schedule](spec.md#user-story-1---prepare-publish-or-schedule-an-announcement-priority-p1), including the gap and conflicting replacement. Verify the overview with and without permission.

### Implementation for User Story 1

- [ ] T007 [P] [US1] Implement draft and confirmed wording in `apps/backend/src/main/java/com/blockout/backend/announcements/domain/Message.java` using [data-model.md](data-model.md#editorial-content) for `Message.Wording mode`, `Message.shared title`, `Message.text`, `Message.sponsor name`, `Message.URL` and `Message.action label`. Cover text alone, per-image wording, an unreachable valid link and the default action label.
- [ ] T008 [P] [US1] Implement the [Paris calendar](data-model.md#calendar) in `apps/backend/src/main/java/com/blockout/backend/announcements/domain/PublicationPeriod.java`. Check the June example, both clock changes, adjacency and future conflicts before excluding a confirmed live replacement.
- [ ] T009 [P] [US1] Map owned images in `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/OrderedImageEntity.java` using [data-model.md](data-model.md#editorial-content) for `Ordered image.Opaque image UUID`, `Ordered image.position`, `Ordered image.private object key`, `Ordered image.detected media type`, `Ordered image.oriented width`, `Ordered image.height`, `Ordered image.individual title` and `Ordered image.text`. Add the announcement namespace in `apps/backend/src/main/java/com/blockout/backend/shared/image/ImageObjects.java` and use the shared decoder and [file lifecycle](data-model.md#consistency-and-files) in `apps/backend/src/main/java/com/blockout/backend/announcements/application/AnnouncementImages.java`. Exercise retained IDs, a sixth image and a failed second upload.
- [ ] T010 [US1] Implement authorized draft reads, full saves and discard in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ManageDraft.java`. Add `announcements.manage` in `apps/backend/src/main/java/com/blockout/backend/access/domain/Permission.java` and project it in `apps/backend/src/main/java/com/blockout/backend/accounts/api/AccountApiMapper.java`. Check rights before processing, then lock the draft and recheck the original account with ActionAuthorization. Include this write in `apps/backend/src/test/java/com/blockout/backend/access/application/DirectAuthorizationIntegrationTest.java` and cover the grant in `apps/backend/src/test/java/com/blockout/backend/access/infrastructure/PermissionPersistenceIntegrationTest.java` and `apps/backend/src/test/java/com/blockout/backend/accounts/api/AccountApiMapperTest.java`.
- [ ] T011 [US1] Implement `apps/backend/src/main/java/com/blockout/backend/announcements/application/PublishAnnouncement.java` using the same transaction order. Confirm the submitted snapshot and expected replacement at acceptance, transfer retained images and clear the draft together. In `apps/backend/src/test/java/com/blockout/backend/announcements/application/PublishAnnouncementIntegrationTest.java` verify a changed target, overlapping writes into an empty calendar and preservation on refusal.
- [ ] T012 [US1] Serve the authorized overview, draft, publication, editable target read and private image operations in `apps/backend/src/main/java/com/blockout/backend/announcements/api/PublishingController.java`. Use one clock and snapshot for the overview. Exercise the generated bindings in `apps/backend/src/test/java/com/blockout/backend/announcements/api/PublishingIntegrationTest.java` for current permissions, successive saves to one draft, explicit bypass, refusal, mixed uploads and a successful read at the created resource location. Distinguish the schedule conflict type from a stale replacement target.
- [ ] T013 [P] [US1] Bind generated operator calls in `apps/mobile/src/features/announcements/api/administration.ts` to ordinary admission and the account query client. Load retained images as private blobs from the backend origin. Use [existing mutation and read recovery](research.md#one-operator-workflow) for invalidation, retained input and files, manual retry and withdrawal of private data on refusal or account change.
- [ ] T014 [P] [US1] Share only the proportional preparation function from `apps/mobile/src/features/support/model/support-images.ts` through `apps/mobile/src/shared/images/prepare-image.ts`. In `apps/mobile/src/features/announcements/forms/announcement-images.tsx` combine retained and new files, preserve wording through reorder and remove, and release discarded local files. Verify F10 still prepares its own attachments.
- [ ] T015 [P] [US1] Build the approved centered card in `apps/mobile/src/features/announcements/components/announcement-card.tsx`. Use the shared control styles and Expo Image with `cachePolicy="none"` for preview and public reading. Keep text left aligned and use the first image's dimensions for the whole carousel, fitting every image without cropping. Exercise reordering, text alone, long text and failed media. Preserve attribution, controls and immediate dismissal. Preview shows audience, dates and the disabled action without public effects.
- [ ] T016 [US1] Compose the shared editor in `apps/mobile/src/features/announcements/forms/announcement-form.tsx` and its route in `apps/mobile/src/app/(ordinary)/administration/announcements/editor.tsx`. Support incomplete saves, discard, resume, shared or individual wording, sponsor, link, dates and preview. Preserve the mounted form, dirty-exit prompt and scroll position. Check future conflicts in the displayed schedule before prompting. Only include the live UUID after explicit confirmation. Block duplicate submission while sending the confirmed values.
- [ ] T017 [US1] Open Annonces directly from `apps/mobile/src/features/access/components/administration-entry.tsx` only for an explicit grant, including an announcement-only operator. Guard the ordinary routes in `apps/mobile/src/app/(ordinary)/administration/announcements/_layout.tsx`. Connect `apps/mobile/src/app/(ordinary)/administration/announcements/index.tsx` to `apps/mobile/src/features/announcements/screens/overview-screen.tsx` with live or empty state, audience, dates, upcoming items, one create or resume action and ordinary refresh. Verify direct entry, revocation during preview and account replacement.

**Checkpoint**: Validate SC-001 from Profile and the operator API without needing the public launch flow.

---

## Phase 4: User Story 2 - Read, dismiss and revisit an announcement (Priority: P1)

**Goal**: Readers can see the same message on an eligible launch, dismiss immediately and return voluntarily without losing their place.

**Independent Test**: Use a known live publication. Compare guest Search with member Home for free, paid, gifted and unresolved rights. Exercise direct entry, slow reads, account changes, a failed link and the [navigation interval](quickstart.md#reader-and-results).

### Implementation for User Story 2

- [ ] T018 [P] [US2] Select the active publication and its currently owned images in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ReadCurrentAnnouncement.java`. Project only [ordinary content](contracts/README.md#ordinary-reading). Check absence, future and ended rows, corrections and retired image references.
- [ ] T019 [P] [US2] Apply the [data-model.md rules for `Announcement.three nonnegative totals`](data-model.md#reading-and-results) in `apps/backend/src/main/java/com/blockout/backend/announcements/application/RecordAnnouncementEvent.java`. Increment only the requested total atomically. Check delayed presses against the original publication and indistinguishable responses for unknown or future IDs.
- [ ] T020 [US2] Implement the three generated ordinary operations in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementReaderController.java`. Admit only their exact methods and paths anonymously in `apps/backend/src/main/java/com/blockout/backend/config/SecurityConfiguration.java`. Check maintenance, personal bypass, binary responses, empty current results, 204 events and isolation from private routes in `apps/backend/src/test/java/com/blockout/backend/announcements/api/AnnouncementReaderIntegrationTest.java`.
- [ ] T021 [P] [US2] Use generated reads and events in `apps/mobile/src/features/announcements/api/reader.ts` with `apps/mobile/src/features/access/ordinary-request.ts`. Separate bypass reads from anonymous data. Use the current publication's backend image references and the US1 card. Keep counting failures silent and never queue a retry.
- [ ] T022 [P] [US2] Connect automatic visibility and native interstitial opening to the same one-time interval start in `apps/mobile/src/features/advertising/interstitial-lifecycle.ts` and `apps/mobile/src/features/advertising/advertising-provider.tsx`. Coordinate presentation with `apps/mobile/src/features/advertising/advertising-privacy.ts` in both arrival orders while leaving consent information refresh independent. Verify misses, opportunities ten and twenty, voluntary access and cold restart.
- [ ] T023 [P] [US2] Apply the [F09 benefit](../006-pro-subscriptions/plan.md) to visible, accessible and static copy in `apps/mobile/src/features/pro/components/pro-offer.tsx`. Check the no-price and reduced-motion cases in `apps/mobile/src/features/pro/__tests__/pro-offer-navigation.test.tsx`. Keep Pro and unresolved rights out of interstitials while preserving announcement access.
- [ ] T024 [US2] Present the shared card in `apps/mobile/src/features/announcements/components/announcement-reader.tsx` with the opening snapshot. On first native visibility mark the installation in memory and AsyncStorage, send the matching opening event once and signal F11 only for automatic display. Preserve the original content, link and ID through dismissal. Verify no count on a slide change, preview, failed presentation or return from a handoff.
- [ ] T025 [US2] Bind deliberate presses in `apps/mobile/src/features/announcements/components/announcement-reader.tsx` to `apps/mobile/src/shared/native/use-native-handoff.ts`. Count after its pending guard and before native opening. Show failures inside the modal with retry and dismissal. Allow the originating screen in `apps/mobile/src/features/support/model/support-context.ts`. Capture the displayed ID before dismissing and open F10 directly for reporting, including as a guest.
- [ ] T026 [US2] Own the [single launch decision](research.md#startup-and-voluntary-reading) above account remounts in `apps/mobile/src/app/_layout.tsx` and `apps/mobile/src/features/announcements/announcement-provider.tsx`. Read the installation marker independently. Start the publication read alongside ordinary startup or, for known guests, once at initial continuation in `apps/mobile/src/features/accounts/hooks/use-guest-navigation.ts`. Only the guest-choice response qualifies for guest entry. Yield to discovery, sign-in, restrictions, a direct destination, pending notification, native prompt, user interaction or loss of foreground. Skip unresolved, previously viewed, superseded or expired candidates at entry without waiting or reopening later.
- [ ] T027 [US2] Connect first focused entry and the fixed badge in `apps/mobile/src/features/following/screens/personal-screen.tsx` and `apps/mobile/src/features/discovery/screens/search-screen.tsx` for their respective audiences. Preserve support and scroll position. Reuse the initial result, update only the badge on late success, refresh on return to the screen or foreground there and require a fresh voluntary read. Discard results for a departed screen, superseded publication or elapsed end before opening. Exercise background failure without blocking the host, in-place retry on a failed tap and confirmed absence in `apps/mobile/src/features/announcements/__tests__/announcement-entry.test.tsx`.

**Checkpoint**: Validate SC-002 and SC-005. The controlled reading sequence produces events for SC-004 before the history UI exists.

---

## Phase 5: User Story 3 - Manage scheduled and live announcements (Priority: P1)

**Goal**: Operators can correct, reschedule, cancel or withdraw the intended announcement independently of the draft.

**Independent Test**: With a separate draft, one live and two future announcements, correct the live link, edit one schedule and cancel the other. Check the [lost-response and withdrawal cases](quickstart.md#editorial-workflow) and verify the next public consultation.

### Implementation for User Story 3

- [ ] T028 [P] [US3] Reuse the US1 target read and implement stage-checked changes in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ManageAnnouncement.java`. Reuse US1 authorization, calendar, media and transaction rules for live corrections, edits moved to today, cancellation and withdrawal. Preserve the separate draft, original live start, identity, counts and final published images. Release cancelled files and dates.
- [ ] T029 [P] [US3] Extend `apps/mobile/src/features/announcements/api/administration.ts` for the generated target reads, edits and stage-specific deletion. Refresh affected queries after acceptance. Exercise a lost acknowledgement and subsequent read failure independently, with no automatic resubmission or mandatory verification read.
- [ ] T030 [US3] Expose the private update, cancellation and withdrawal operations in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementChangesController.java`. Check midnight transitions, stale targets, earlier click totals after link removal, overlapping extensions and replacement with `apps/backend/src/test/java/com/blockout/backend/announcements/api/AnnouncementChangesIntegrationTest.java`. Verify cancellation produces no ended row.
- [ ] T031 [US3] Connect future and live actions in `apps/mobile/src/features/announcements/screens/overview-screen.tsx` to the same `apps/mobile/src/features/announcements/forms/announcement-form.tsx`. Preserve the original live start and distinguish cancellation from withdrawal. When moving a start to today, exclude the edited row and apply T016 before replacing the confirmed target. Verify manual recovery, independent draft state and no repeat opening after correction.

**Checkpoint**: Validate SC-003 with the same installation before and after the change. Earlier publications never resume.

---

## Phase 6: User Story 4 - Review past announcements and results (Priority: P2)

**Goal**: Operators can review live totals and find each ended publication once, with its final cover, actual period and totals.

**Independent Test**: Use a month-spanning publication and two ending on one day, including a text-only message. Check the order and separate totals. Compare preview, swipes, automatic display, voluntary opening and two deliberate presses against SC-004.

### Implementation for User Story 4

- [ ] T032 [P] [US4] Read authorized history in `apps/backend/src/main/java/com/blockout/backend/announcements/application/ReadAnnouncementHistory.java` with the [history cursor and summary](contracts/README.md#operator-operations). Order by actual end and UUID, derive the label from final wording and expose only a final cover through the private image read in `apps/backend/src/main/java/com/blockout/backend/announcements/api/PublishingController.java`.
- [ ] T033 [P] [US4] Bind the generated history query in `apps/mobile/src/features/announcements/api/administration.ts` and show the three totals for live and ended announcements through `apps/mobile/src/features/announcements/components/announcement-results.tsx`. Add live results to `apps/mobile/src/features/announcements/screens/overview-screen.tsx`. Keep an operator's own public viewing state independent.
- [ ] T034 [US4] Serve history in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementHistoryController.java`. Verify private access, retained final media, missing covers, same-day ordering, pagination and delayed counts in `apps/backend/src/test/java/com/blockout/backend/announcements/api/AnnouncementHistoryIntegrationTest.java`.
- [ ] T035 [US4] Link the overview to `apps/mobile/src/app/(ordinary)/administration/announcements/history.tsx` and render summaries in `apps/mobile/src/features/announcements/screens/history-screen.tsx`. Preserve loaded rows on a failed next page. Exercise empty, retry, refresh, absent image and access withdrawal with the shared list behavior.

**Checkpoint**: Validate SC-004 with the controlled sequence and separate records for the two same-day publications.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Verify the integrated feature and distinguish local evidence from native and release checks.

- [ ] T036 Follow `specs/015-in-app-announcements/quickstart.md` from clean generation through repository verification. Exercise the actual generated mobile calls against the local Spring endpoints, including mixed multipart uploads, images and 204 results. Verify all four acceptance journeys. Keep generated outputs out of Git.
- [ ] T037 Compare both journeys with the approved design on iOS and Android using the [native scope](../003-shared-quality/quickstart.md#native-ui-and-approved-design) and `specs/015-in-app-announcements/quickstart.md`. Cover both themes, shared solid white neutral controls, keyboard and focus, large text, reduced motion, narrow screens, image failures, native links, competing prompts and return navigation. Verify a real upload and read with the authorized isolated bucket. Record any unverified native or provider behavior.
- [ ] T038 Before sponsored release, verify [F11 FR-038](../004-advertising-privacy-legal/spec.md#entitlements-and-advertising-choices) and the [Pro commitment](../006-pro-subscriptions/spec.md#assumptions-and-dependencies) against the actual paywall, existing subscribers, store listings, disclosures and `apps/backend/src/main/resources/static/legals/terms.html`. Use the [release checks](quickstart.md#native-and-release-checks) and flag unresolved conflicts before enabling sponsored content.

---

## Dependencies & Execution Order

### Phase Dependencies

- Setup → Foundational → US1 → US2 → US3 → US4 → Polish is the proposed review order.
- Run T001–T006 in order so the generated bindings are available to backend checks. Keep the migration and compatible provider ahead of mobile rollout.

### User Story Dependencies

- **US1** builds on the foundation. Its operator API and preview establish the first usable increment.
- **US2** consumes the publication records and card from US1. Known live content suffices to exercise the reader.
- **US3** reuses US1 editing and publication rules. The reader from US2 verifies corrections without another automatic display.
- **US4** uses US1 publication periods and US2 events. Prepared ended rows permit independent history checks. Verify cancellation and withdrawal together with US3 before final acceptance.

### Within Each User Story

- Exercise the relevant acceptance cases at the changed boundary. Keep domain rules before dependent writes, writes before controllers and generated operations before callers.
- Complete each story's independent check before accepting its increment. Run integrated checks after all four stories.

### Parallel Opportunities

Use the groups below after earlier prerequisites. The service and generated client changes in US3 and US4 can proceed independently before integration.

---

## Parallel Example: User Story 1

```text
T007 Message validation | T008 Paris periods | T009 Image ownership
After T012
T013 Operator calls | T014 Image selection | T015 Preview card
```

## Parallel Example: User Story 2

```text
T018 Active content | T019 Event increments
After T020
T021 Reader calls | T022 Advertising lifecycle | T023 Pro copy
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

Stack the following review units on their predecessors. Keep detailed work in this file.

1. Contract and foundation (T001–T006).
2. Operator API for preparing and publishing (T007–T012).
3. Operator editor, preview and overview (T013–T017).
4. Public reads, images and aggregate events (T018–T020).
5. Mobile reading, reporting and navigation interval (T021–T027).
6. Live and scheduled changes (T028–T031).
7. Results and history (T032–T035), followed by integrated qualification (T036–T038).

### Parallel Team Strategy

Work within each group of independent tasks above. Integrate changes to the common editor, overview and reader in story order. Reuse earlier checks when their boundaries remain unchanged.

---

## Notes

- Mark a task complete when its work and applicable checks are complete. Record evidence and limits in the existing review.
- Use the existing owner-managed permission procedure and isolated services. Keep private design references and provider data outside Git.

---
description: "Implementation tasks for in-app announcements"
---

# Tasks: In-app announcements

**Input**: [Specification](spec.md), [plan](plan.md), [research](research.md), [data model](data-model.md), [contract design](contracts/announcements.md) and [quickstart](quickstart.md).

**Prerequisites**: The specification PR is merged. The checked requirements checklist covers specification quality.

**Tests**: The regression tasks cover the publication and presentation boundaries specified by the acceptance scenarios. Write and run them before the corresponding implementation. Use the quickstart for end-to-end qualification.

**Organization**: Tasks are grouped by user story and sequenced by dependency.

## Format: `[ID] [P?] [Story] Description`

`[P]` marks work that can proceed in parallel once its listed dependencies are met. `[US1]`, `[US2]` and `[US3]` identify the owning user story.

## Path Conventions

Canonical mobile HTTP files live in `contracts/http/mobile/`. Runtime and test changes use the existing `apps/backend/` and `apps/mobile/` workspaces.

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Establish the interface used by the backend and the native client.

- [ ] T001 Author and lint the F15 routes and schemas in `contracts/http/mobile/openapi.yaml` and `contracts/http/mobile/announcements/paths.yaml` and `contracts/http/mobile/announcements/schemas.yaml`. Add the account capability to `contracts/http/mobile/accounts/schemas.yaml`. Apply the operation-specific F12 admission responses and run both generators. (FR-001–FR-005, FR-007, FR-009–FR-012, FR-015)

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Use the existing backend to store and read the current card and banner under F12 admission.

- [ ] T002 Specify the ordinary metadata and media boundary cases in `apps/backend/src/test/java/com/blockout/backend/announcements/PublishedAnnouncementsIntegrationTest.java`. Cover guest and bypass admission, known expiry and stale image references before implementing the reads. (A04, A08–A09, A11)
- [ ] T003 [P] Add the additive `apps/backend/src/main/resources/db/changelog/announcements.xml` and include it in `apps/backend/src/main/resources/db/changelog/db.changelog-master.xml`. Implement the two empty slots and ordered current pages under `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/`. Use `PublicationSlot.format`, `PublicationSlot.revision`, `PublicationSlot.publicationId` and `PublicationSlot.endsAt` from the [data model](data-model.md#publication-slots). (FR-003, FR-004, FR-011)
- [ ] T004 [P] Add the grant and account projection in `apps/backend/src/main/java/com/blockout/backend/access/domain/Permission.java` and `apps/backend/src/main/java/com/blockout/backend/accounts/api/AccountApiMapper.java`. Register the two guest-capable reads and three operational Administration routes in `apps/backend/src/main/java/com/blockout/backend/config/SecurityConfiguration.java` according to the contract. (FR-001, FR-007)
- [ ] T005 Implement the active snapshot and image reads in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementsController.java` and their feature-owned read logic. Reuse the server clock, ordinary admission and private image storage. (FR-004, FR-007, FR-011)

**Checkpoint**: A seeded publication can be read under ordinary admission, with only current unexpired media available.

## Phase 3: User Story 1 - Publish and withdraw a message (Priority: P1)

**Goal**: Let an operator preview a mounted draft, then publish, replace or withdraw either format independently.

**Independent Test**: Exercise both formats on an authorized fixture account and repeat with a withheld grant or an unsuccessful command. Compare published content before and after each operation. (A01–A04, A13)

### Tests for User Story 1

- [ ] T006 [P] [US1] Define command regression cases in `apps/backend/src/test/java/com/blockout/backend/announcements/AnnouncementSettingsIntegrationTest.java` for current permission, exact-target conflict, multipart limits and publication rollback. (A02–A04, A13)
- [ ] T007 [P] [US1] Define Administration regression cases in `apps/mobile/src/features/announcements/__tests__/administration.test.tsx` for preview isolation, failed settings reads, manual recovery and draft retention after a failed command. (A01, A03, A13)

### Implementation for User Story 1

- [ ] T008 [P] [US1] Implement settings, publication and withdrawal in `apps/backend/src/main/java/com/blockout/backend/announcements/api/AnnouncementSettingsController.java` and its application logic. Reuse current authorization and transaction-aware S3 cleanup. Apply `CardContent.pages`, `CardContent.textMode`, `CardContent.sharedCopy`, `CardContent.action`, `CardContent.palette`, `CardPage.position`, `CardPage.objectKey`, `CardPage.mediaType`, `CardPage.dimensions`, `CardPage.altText`, `CardPage.copy`, `BannerContent.text` and `BannerContent.tone` from the [data model](data-model.md#publication-slots). (FR-001–FR-005, FR-009, FR-011–FR-012, FR-015)
- [ ] T009 [P] [US1] Build the shared card in `apps/mobile/src/features/announcements/components/announcement-card.tsx`. Apply the common frame, optional footer, native pager and accessible controls. Render `CardContent.pages`, `CardContent.textMode`, `CardContent.sharedCopy`, `CardContent.action`, `CardContent.palette`, `CardPage.dimensions`, `CardPage.altText` and `CardPage.copy` from the [data model](data-model.md#publication-slots). (FR-005, FR-010–FR-015)
- [ ] T010 [P] [US1] Build the shared banner in `apps/mobile/src/features/announcements/components/announcement-banner.tsx` with the two tones, on-demand overflow and stationary accessible text. Apply `BannerContent.text` and `BannerContent.tone` from the [data model](data-model.md#publication-slots). (FR-009, FR-010)
- [ ] T011 [US1] Add the editor in `apps/mobile/src/app/(operations)/administration/announcements.tsx`. Wire its guard in `apps/mobile/src/app/(operations)/_layout.tsx`, the capability aggregate in `apps/mobile/src/features/access/api/use-administration-capabilities.ts` and the entry in `apps/mobile/src/features/access/screens/administration-screen.tsx`. Use the shared form, native image preparation and read/command feedback. Preview with T009/T010. (FR-001, FR-002, FR-009, FR-011–FR-012, FR-015)

**Checkpoint**: An operator can demonstrate both formats in preview and exercise each publication command against the local backend.

## Phase 4: User Story 2 - See a relevant announcement once (Priority: P1)

**Goal**: Present a current card during eligible entry and preserve the direct match journey.

**Independent Test**: Seed a card through a fixture. Exercise ordinary entry, direct match entry, dismissal, relaunch and a newer publication. (A05–A09, A12, A14–A15)

### Tests for User Story 2

- [ ] T012 [US2] Define launch priority, presentation callback, receipt failure and page action cases in `apps/mobile/src/features/announcements/__tests__/card-presentation.test.tsx`. (A05–A09, A12, A14–A15)

### Implementation for User Story 2

- [ ] T013 [US2] Implement the optional shared metadata query in `apps/mobile/src/features/announcements/api/use-announcements.ts` with the generated read, ordinary admission and bounded launch behavior. (FR-004, FR-006, FR-007)
- [ ] T014 [US2] Connect the single opportunity and modal in `apps/mobile/src/app/_layout.tsx` and `apps/mobile/src/features/announcements/components/announcement-presentation.tsx`. Use the resolved Router destination, the F07 owner in `apps/mobile/src/features/notifications/native/notification-lifecycle.tsx` and the existing entry state in `apps/mobile/src/features/discovery/screens/search-screen.tsx` and `apps/mobile/src/features/following/screens/personal-screen.tsx` to end eligibility when that context changes. Reuse T009, the existing media admission and action flows, and record `SeenCard.publicationId` on native presentation as defined in the [data model](data-model.md#publication-slots). (FR-005–FR-008, FR-010, FR-013–FR-014)

**Checkpoint**: A seeded card can appear in the intended entry context and a direct match retains priority at cold and warm entry.

## Phase 5: User Story 3 - Read a notice in the ordinary screen (Priority: P2)

**Goal**: Display a temporary banner inside the ordinary content without taking over navigation.

**Independent Test**: Seed a banner and check both entry surfaces, overflow, expiry and scrolling. Exercise coexistence with a card when both integrations are available. (A10–A12)

### Tests for User Story 3

- [ ] T015 [US3] Define banner entry, known expiry and independence from dismissal in `apps/mobile/src/features/announcements/__tests__/banner.test.tsx` using fixture data. (A10–A12)

### Implementation for User Story 3

- [ ] T016 [US3] Mount T010 with the shared read from T013 in `apps/mobile/src/features/following/screens/personal-screen.tsx` and `apps/mobile/src/features/discovery/screens/search-screen.tsx`. Apply known expiry on ordinary read, entry and foreground return. (FR-004, FR-007, FR-009, FR-010)

**Checkpoint**: The banner is usable with a banner-only fixture on both entry surfaces. It remains available when a card is closed.

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Qualify the integrated behavior across backend, contract and native boundaries.

- [ ] T017 Run the provider and generated consumer checks for `contracts/http/mobile/openapi.yaml` and the iOS and Android scenarios in [quickstart.md](quickstart.md). Record the exercised boundaries and remaining provider limits in the implementation PRs. (SC-001–SC-003)

## Dependencies & Execution Order

### Phase Dependencies

- Setup establishes the generated interface. Foundation implements and qualifies shared persistence, admission and ordinary reads.
- T003 and T004 may proceed together after T002. T005 needs both.
- Finish the relevant story work before its integrated qualification in T017.

### User Story Dependencies

- **US1 (P1)**: Depends on Foundation. T008 needs the backend command regression in T006. T009 and T010 use the preview cases in T007. T011 needs the shared renderers and generated settings contract. The fully connected editor also needs T008.
- **US2 (P1)**: T012 can use fixtures. T013 needs the provider contract and ordinary read from Foundation. T014 needs T009 and T013, and can be verified without publishing through the editor.
- **US3 (P2)**: T015 can use fixtures. T016 needs T010 and T013. T016 follows T014 on the shared entry screens. Full coexistence is qualified once both integrations are available.

### Within Each User Story

- Write and observe the targeted regression tests fail before implementing their behavior.
- Integrate each story through its ordinary entry point and run its independent test before final qualification.

### Parallel Opportunities

- T006 and T007 use different test files. Once the relevant tests are in place, T008, T009 and T010 use independent runtime files.
- With Foundation available, T012 can proceed while the Administration editor is built. T015 can proceed alongside T014 with a fixture snapshot.

## Parallel Example: User Story 1

Run T006 for backend commands and T007 for the mounted Administration form in parallel.

## Parallel Example: User Story 2

Prepare T012 against local card and notification fixtures while T011 connects the operator editor.

## Parallel Example: User Story 3

Prepare T015 against a banner fixture while T014 connects the ordinary launch modal.

## Implementation Strategy

### MVP First (User Story 1 Only)

Complete Setup and Foundation, then demonstrate operator preview, publication and withdrawal on the local backend.

### Incremental Delivery

Add the ordinary card launch and qualify US2 with a seeded card. Add the banner integration and qualify US3 alone and alongside the card. Run T017 on the combined candidate before release.

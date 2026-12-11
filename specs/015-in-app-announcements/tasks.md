---
description: "Implementation tasks for in-app announcements"
---

# Tasks: In-app announcements

**Input**: [Specification](spec.md), [plan](plan.md), [data model](data-model.md), [contract design](contracts/announcements.md), [research](research.md) and [quickstart](quickstart.md).

Start these tasks after the specification PR is merged. Tasks are grouped by story. `[P]` tasks may run in parallel after the prerequisites for their phase.

## Phase 1 - Setup

- [ ] T001 Author and lint the canonical F15 operations and schemas, including the account capability and multipart upload, in `contracts/http/mobile/openapi.yaml` and `contracts/http/mobile/announcements/`. Generate backend and mobile bindings using the repository targets. (FR-001–FR-005, FR-011–FR-012)
- [ ] T002 Add the two fixed slots and ordered current-image storage in `apps/backend/src/main/resources/db/changelog/db.changelog-master.xml` and `apps/backend/src/main/java/com/blockout/backend/announcements/infrastructure/`. Bind `PublicationSlot.format`, `PublicationSlot.revision`, `PublicationSlot.publicationId` and `PublicationSlot.endsAt` from the [data model](data-model.md#publication-slots). (FR-003, FR-004, FR-011)

## Phase 2 - Foundation

- [ ] T003 [P] Add the current `announcements.manage` grant, account capability projection and F12 operational admission for settings routes in `apps/backend/src/main/java/com/blockout/backend/access/domain/Permission.java`, `apps/backend/src/main/java/com/blockout/backend/config/SecurityConfiguration.java` and the existing account capability mapping. (FR-001, FR-007)
- [ ] T004 Implement the consistent active-slot projection and current media reads with the existing clock and storage interfaces in `apps/backend/src/main/java/com/blockout/backend/announcements/`. Exercise guest and admitted account reads, expiration and invalid image references. (FR-004, FR-007, FR-011)
- [ ] T005 [P] Build the shared presentational card in `apps/mobile/src/features/announcements/components/announcement-card.tsx` using the existing theme, paged ScrollView pattern and image/action components. Support the common frame, optional content, reachable close, accessible page navigation and reduced motion. Applies `CardContent.pages`, `CardContent.textMode`, `CardContent.sharedCopy`, `CardContent.action`, `CardContent.palette`, `CardPage.dimensions`, `CardPage.altText` and `CardPage.copy` from the [data model](data-model.md#publication-slots). (FR-005, FR-010–FR-015)
- [ ] T006 [P] Build the shared notice renderer in `apps/mobile/src/features/announcements/components/announcement-banner.tsx`, with theme tones, on-demand overflow and readable stationary text when needed. Apply `BannerContent.text` and `BannerContent.tone` from the [data model](data-model.md#publication-slots). (FR-009, FR-010)

## Phase 3 - Publish and withdraw a message (US1, P1)

**Independent check**: Preview while a publication is live, then publish both formats and replace or withdraw one. Exercise refusal and expiration. (A01–A04, A13)

- [ ] T007 [US1] Implement authorized settings, compare-and-set publication and withdrawal, image validation and transaction-aware S3 replacement/cleanup in `apps/backend/src/main/java/com/blockout/backend/announcements/`. Enforce `CardContent.pages`, `CardContent.textMode`, `CardContent.sharedCopy`, `CardContent.action`, `CardContent.palette`, `CardPage.position`, `CardPage.objectKey`, `CardPage.mediaType`, `CardPage.dimensions`, `CardPage.altText`, `CardPage.copy`, `BannerContent.text` and `BannerContent.tone` from the [data model](data-model.md#publication-slots). (FR-001–FR-005, FR-009, FR-011–FR-012, FR-015)
- [ ] T008 [P] [US1] Add the capability-gated editor and preview in `apps/mobile/src/app/(operations)/administration/announcements.tsx` and `apps/mobile/src/features/announcements/`. Integrate the command aggregate in `apps/mobile/src/features/access/api/use-administration-capabilities.ts`, the operations guard and Administration entry. Use the mounted form and native preparation flow with inputs for the image text alternatives. A rejected publish leaves input and file selection available. (FR-001, FR-002, FR-009, FR-011–FR-012, FR-015)
- [ ] T009 [US1] Qualify publication, conflict, expiration, revoked permission, multipart limits and image rollback in `apps/backend/src/test/java/com/blockout/backend/announcements/`. Check editor retention and preview isolation in `apps/mobile/src/features/announcements/__tests__/administration.test.tsx`. (A01–A04, A13)

## Phase 4 - See an announcement once (US2, P1)

**Independent check**: Use a published or fixture card to exercise cold ordinary entry and direct match entry, then repeat across sessions and publications. (A05–A09, A14–A15)

- [ ] T010 [US2] Connect the fresh snapshot and single card opportunity to `apps/mobile/src/app/_layout.tsx` and its Home/Search entry surfaces. Coordinate initial app links and native notification routing through `apps/mobile/src/app/+native-intent.ts` and `apps/mobile/src/features/notifications/native/notification-lifecycle.tsx`. (FR-004, FR-006–FR-008)
- [ ] T011 [US2] Present the shared card in a native modal and implement `SeenCard.publicationId` from the [data model](data-model.md#publication-slots) using one AsyncStorage key written on native presentation. Cancel a pending presentation and dismiss an open modal when an admitted direct match takes priority. Ignore invalidated callbacks and retain an earned receipt. Apply the existing authenticated binary read under F12 bypass. Keep artwork fallback and action availability independent of the marker. (FR-005–FR-008, FR-010, FR-013–FR-014)
- [ ] T012 [US2] Verify launch arbitration, persistence, no late presentation, paging and accessibility under `apps/mobile/src/features/announcements/__tests__/` and the native steps in [quickstart.md](quickstart.md), including page text alternatives and focus on the active page. (A05–A09, A12, A14–A15)

## Phase 5 - Read a notice in the ordinary screen (US3, P2)

**Independent check**: Use a live or fixture banner in signed-in Home and main guest Search, scroll past it and check coexistence, expiration and removal. (A10–A12)

- [ ] T013 [US3] Mount the shared notice at the top of the scrolling content in `apps/mobile/src/features/following/screens/personal-screen.tsx` and `apps/mobile/src/features/discovery/screens/search-screen.tsx`. Use the shared snapshot from T010, including when a card is closed or unavailable. Hide the banner at a known expiry without polling. (FR-004, FR-007, FR-009, FR-010)
- [ ] T014 [US3] Verify both entry surfaces, tones, overflow, expiration and card coexistence in `apps/mobile/src/features/announcements/__tests__/banner.test.tsx` and the native steps in [quickstart.md](quickstart.md). (A10–A12)

## Final Phase - Verification

- [ ] T015 Run the contract and generated consumer checks and qualify both native platforms using [quickstart.md](quickstart.md). Review `contracts/http/mobile/openapi.yaml` and record results and provider limits in the implementation PRs.

## Dependencies and incremental delivery

- Complete T001–T002 before backend foundation. T003, T005 and T006 operate on independent files. T004 and T007 share the back-end feature and run in order.
- Deliver US1 with both formats previewable. US2 and US3 can be checked with fixtures independently of operator setup. Land the snapshot integration in T010 before attaching the two banner entry surfaces in T013.
- Example parallel work after T001–T002: complete T003 in access, T005 in the card renderer and T006 in the banner renderer. Once the public read is available, T008 can proceed while the publication transaction is finalized using the agreed contract.

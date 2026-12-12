# Implementation Plan: In-app announcements

**Branch**: `docs/in-app-announcements` | **Date**: 2026-12-11 | **Spec**: [F15](spec.md)

**Input**: [F15 specification](spec.md), the [F12 administration and admission plan](../013-administration-app-configuration/plan.md) and the [F13 shared foundation](../003-shared-quality/plan.md).

## Summary

Publish one announcement card and one banner independently through the existing administration. A fresh ordinary read returns the active content in one snapshot. Each installation remembers one presented publication locally. The card uses native paging and the banner lives inside the existing Home and guest Search content.

## Technical Context

**Language/Version**: Java 25 LTS and TypeScript. Expo SDK 58 and React Native 0.88 follow F13.

**Primary Dependencies**: Spring Boot, Spring Security, JPA, Liquibase and the existing AWS S3 integration; Expo Router, TanStack Query, React Hook Form, AsyncStorage and Reanimated. Use the existing [OpenAPI generation toolchain](../003-shared-quality/plan.md#technical-context).

**Storage**: PostgreSQL for two current publication slots and ordered card pages, private S3 for the image bytes and one installation-local AsyncStorage key for the last presented card.

**Testing**: Existing JUnit, Spring MVC and disposable PostgreSQL integration tests, Jest Expo and React Native Testing Library. Check presentation and navigation in compatible iOS and Android clients within the F13 qualification scope.

**Target Platform**: Supported iOS and Android phones under F13 and the existing Blockout backend.

**Project Type**: A feature of the existing mobile and backend workspace.

**Performance Goals**: One metadata read on ordinary entry, with media transferred separately when needed. The public read returns the current contents of two slots and at most seven card pages.

**Constraints**: Current F12 admission and permission checks, immediate close, direct match priority and optional announcement data. Use the existing multipart limits and shared error behavior.

**Scale/Scope**: One card, one banner and one Administration route. Publication and withdrawal are manual.

## Constitution Check

| Principle                    | Planning gate                                                                                                                                                                                              |
| ---------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| I — Product intent           | [F15](spec.md) owns the accepted operator, card and banner behavior.                                                                                                                                       |
| II — Domain integrity        | F03/F07 own exact match routing. F12 owns admission and operator authorization. F04/F06 own Search and Home. F13 owns shared controls, themes and accessibility.                                           |
| III — Design review          | The maintainer approved the direction and the representative compositions: a card with a separate footer and overlaid indicator, and a slim, full-width text banner with two tones and on-demand overflow. |
| IV — Contract first          | Author the canonical mobile OpenAPI operations before dependent backend and app changes. Generate and verify both consumers with the existing pipeline.                                                    |
| V — Proportionate simplicity | Use two current publication slots, the mounted form, one optional read, native paging and one local presentation marker.                                                                                   |

Post-design check passed for the planning artifacts. [Research](research.md) records the technical trade-offs. The [contract design](contracts/announcements.md) records the planned provider and consumers. The [quickstart](quickstart.md) defines implementation qualification.

## Project Structure

### Documentation (this feature)

```text
specs/015-in-app-announcements/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/announcements.md
├── quickstart.md
├── tasks.md
└── checklists/requirements.md
```

### Source Code (repository root)

```text
contracts/http/mobile/
└── announcements/
apps/backend/
├── src/main/java/com/blockout/backend/announcements/
├── src/main/resources/db/changelog/
└── src/test/java/com/blockout/backend/announcements/
apps/mobile/
├── src/app/(operations)/administration/
└── src/features/announcements/
    └── __tests__/
```

**Structure Decision**: Add a backend feature and a mobile feature within the existing processes. Extend the existing contract root, grants, guards, Administration entry and ordinary Home/Search routes in place.

## Implementation

### Publication and preview

- Use the [F13 form conventions](../003-shared-quality/plan.md#frontend-form-conventions) for the mounted React Hook Form draft, prepared images, inline validation and preview. Preview uses the same renderer as publication. A failed settings read uses the common read card and its read-only Retry. A failed or lost command uses ordinary action feedback and leaves the draft and files available for explicit resubmission. Use the ordinary settings read and replacement confirmation to resolve a definite conflict.
- Publish or withdraw one slot in a transaction. The current UUID identifies the publication the operator is acting on. Internal optimistic versioning protects concurrent writes. Use the [data model](data-model.md#lifecycle) and the existing private image storage and transaction cleanup.
- Extend the existing Administration entry and capability aggregate with `announcements.manage`. Apply current-read and locked write authorization under F12. The [contract design](contracts/announcements.md) records operational admission for settings and ordinary admission for published content.

### Ordinary presentation

- Share one fresh ordinary Query read for both formats when Home or guest Search first becomes eligible. Make one attempt for the optional launch read. Failure ends the card opportunity and quietly leaves the entry usable under the existing F12 admission rules. The same read serves the banner on ordinary entry after a direct match.
- Keep one card opportunity at the app root. Use the resolved Router destination and let the existing [F07 notification lifecycle](../011-notifications-delivery/plan.md#inbox-retention-and-mobile-state) signal when it has checked the initial response. The existing match route and notification paths consume any pending opportunity and close an open card. A card can open only while the initial entry context still applies, using existing focus and entry state on Home and Search. Navigation, return from a match and foreground return do not rearm the opportunity.
- At `Modal.onShow`, record the current candidate's UUID in memory, then in one installation-local `AsyncStorage` key. Ignore callbacks for a cancelled candidate. A marker read failure leaves the launch without a card. The in-memory receipt covers the current launch if persistence fails.
- Render the whole artwork in the common first-image frame, with the separate optional footer and a reachable close control. Route actions through the existing flows described in the [contract design](contracts/announcements.md). Reuse the sporting-image transport, including the authenticated binary read under explicit maintenance bypass. Use the shared passive image fallback. A failed image keeps its page. Only an artwork-only card needs a usable image before it opens. Use the normal image load and try the next page only if that load fails while the launch is still eligible. An eligible card with usable text or action can open without waiting for the artwork.
- Use the horizontal paged `ScrollView` and one settled index for page content and selection. Existing Reanimated can derive dot emphasis from scroll progress while respecting reduced motion. Reuse shared theme roles, typography, `Button` and `IconButton`. Expose previous and next page actions through the pager so the compact dots can remain indicators.
- Mount the banner in the scrolling content of both entry screens. Use the shared theme’s information and disruption color pairs for the approved announcement banner. Keep the visible strip compact and give its overflow control the standard native touch target. The banner uses the shared read independently of the card. Filter known expiry before new display and on ordinary read, entry and foreground events, following [F07's expiry convention](../011-notifications-delivery/plan.md#inbox-retention-and-mobile-state). A stationary screen may retain a banner until the next such event. An overflowing line has one on-demand pass with pause and resume. Use stationary text for enlarged text or reduced motion.

## Qualification

Apply the additive Liquibase changeset through the [F13 schema lifecycle](../003-shared-quality/plan.md#runtime-data-and-consistency). Deploy the backend before its mobile consumer.

Use the [quickstart](quickstart.md) for backend publish/replace/withdraw, permission changes and media-rollback checks, generated client/server compatibility, first presentation and route priority, and iOS and Android paging, controls and applicable F13 accessibility settings. Derive issue work from [tasks.md](tasks.md) after the documentation PR merges.

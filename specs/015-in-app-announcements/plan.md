# Implementation Plan: In-app announcements

**Branch**: `docs/in-app-announcements` | **Date**: 2026-12-11 | **Spec**: [F15](spec.md)

## Summary

Publish one announcement card and one banner independently through the existing administration. A fresh ordinary read returns the active content in one snapshot. Each installation remembers one presented publication locally. The card uses native paging and the banner lives inside the existing Home and guest Search content.

## Technical Context

**Runtime**: Existing Spring Boot and Liquibase backend on Java 25, PostgreSQL and private S3, plus Expo SDK 58 and React Native 0.88 on iOS 16.4+ and the existing Android support range.

**Boundaries**: [Mobile HTTP contracts](../../contracts/http/mobile/openapi.yaml), F12 admission and action grants, existing app routes and local `AsyncStorage`. F15 adds a backend feature and app feature within the existing processes. The public read returns only the current content for the two slots. Media is fetched separately when needed. The read sends no installation state.

## Constitution Check

- The maintainer approved the card and banner direction and the representative card composition, including the separate footer and the overlaid indicator. Use the existing UI Library roles.
- F15 owns publication and presentation. F03/F07 retain exact match routing. F12 retains ordinary admission and operator authorization. F04/F06 provide the scrolling entry surfaces, and F13 owns shared controls, themes and accessibility.
- Author the canonical mobile OpenAPI operations before dependent backend and app changes. Use the existing generators and check both consumers.
- Use existing form, storage and paging primitives. Two versioned slots are sufficient. Keep the receipt on the installation and let the existing release checks qualify the native behavior.
- Add the PostgreSQL schema through an additive Liquibase changeset using the [F13 lifecycle](../003-shared-quality/plan.md#runtime-data-and-consistency). Deploy the backend before enabling its consumer in the mobile release.

## Implementation

### Publication and preview

- Use the [F13 form conventions](../003-shared-quality/plan.md#frontend-form-conventions) for the mounted React Hook Form draft, prepared images, inline validation and preview. Preview uses the same renderer as publication. A failed settings read uses the common read card and its read-only Retry. A failed or lost command uses ordinary action feedback and leaves the draft and files available for explicit resubmission. Use the ordinary settings read and replacement confirmation to resolve a definite conflict.
- Publish or withdraw one slot in a transaction. The current UUID identifies the publication the operator is acting on. Internal optimistic versioning protects concurrent writes. Use the [data model](data-model.md#lifecycle) and the existing private image storage and transaction cleanup.
- Extend the existing Administration entry and capability aggregate with `announcements.manage`. Apply current-read and locked write authorization under F12. The [contract design](contracts/announcements.md) records operational admission for settings and ordinary admission for published content.

### Ordinary presentation

- Share one fresh ordinary Query read for both formats when Home or guest Search first becomes eligible. Make one attempt for the optional launch read. Failure ends the card opportunity and quietly leaves the entry usable under the existing F12 admission rules. The same read serves the banner on ordinary entry after a direct match.
- Keep one card opportunity at the app root. Use the resolved Router destination and let the existing [F07 notification lifecycle](../011-notifications-delivery/plan.md#inbox-retention-and-mobile-state) signal when it has checked the initial response. The existing match route and notification paths consume any pending opportunity and close an open card. A card can open only while the initial entry context still applies, using the existing focus and search state. Navigation, return from a match and foreground return do not rearm the opportunity.
- At `Modal.onShow`, record the current candidate's UUID in memory, then in one installation-local `AsyncStorage` key. Ignore callbacks for a cancelled candidate. A marker read failure leaves the launch without a card. The in-memory receipt covers the current launch if persistence fails.
- Render the whole artwork in the common first-image frame, with the separate optional footer and a reachable close control. Reuse existing destinations and the sporting-image transport, including the authenticated binary read under explicit maintenance bypass. Use the shared passive image fallback. A failed image keeps its page. Only an artwork-only card needs a usable image before it opens. Use the normal image load and try the next page only if that load fails while the launch is still eligible. An eligible card with usable text or action can open without waiting for the artwork.
- Use the horizontal paged `ScrollView` and one settled index for page content and selection. Existing Reanimated can derive dot emphasis from scroll progress while respecting reduced motion. Reuse shared theme roles, typography, `Button` and `IconButton`. Expose previous and next page actions through the pager so the compact dots can remain indicators.
- Mount the banner in the scrolling content of both entry screens. Use existing theme status roles and the shared read independently of the card. Filter known expiry before new display and on ordinary read, entry and foreground events, following [F07's expiry convention](../011-notifications-delivery/plan.md#inbox-retention-and-mobile-state). A stationary screen may retain a banner until the next such event. An overflowing line has one on-demand pass with pause and resume. Use stationary text for enlarged text or reduced motion.

## Project Structure

```text
specs/015-in-app-announcements/
  spec.md
  plan.md
  research.md
  data-model.md
  contracts/announcements.md
  quickstart.md
  tasks.md
contracts/http/mobile/
apps/backend/src/main/java/com/blockout/backend/announcements/
apps/mobile/src/features/announcements/
```

The feature's contract document is a design input for the canonical OpenAPI change during implementation. Extend existing admission, navigation, shared controls and Administration entry in place.

## Qualification

Use the [quickstart](quickstart.md) for backend publish/replace/withdraw, permission changes and media-rollback checks, generated client/server compatibility, first presentation and route priority, and iOS and Android paging, controls and applicable F13 accessibility settings. Derive issue work from [tasks.md](tasks.md) after the documentation PR merges.

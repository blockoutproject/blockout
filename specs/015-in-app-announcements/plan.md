# Implementation Plan: In-app announcements

**Branch**: `docs/in-app-announcements` | **Date**: 2026-12-11 | **Spec**: [F15](spec.md)

## Summary

Publish one announcement card and one banner independently through the existing administration. A fresh ordinary read returns the active content in one snapshot. Each installation remembers one presented publication locally. The card uses native paging and the banner lives inside the existing Home and guest Search content.

## Technical Context

**Runtime**: Existing Spring Boot and Liquibase backend on Java 25, PostgreSQL and private S3, plus Expo SDK 58 and React Native 0.88 on iOS 16.4+ and the existing Android support range.

**Boundaries**: [Mobile HTTP contracts](../../contracts/http/mobile/openapi.yaml), F12 admission and action grants, existing app routes and local `AsyncStorage`. F15 adds a backend feature and app feature within the existing processes. The public read touches at most two slot records and seven page records. Media is fetched separately when needed. The read sends no installation state.

## Constitution Check

- The maintainer approved the direction and representative composition for the announcement card and the scrolling notice. Carry the corresponding UI Library roles into production. The design review record is maintained privately.
- F15 owns publication and presentation. F03/F07 retain exact match routing. F12 retains ordinary admission and operator authorization. F04/F06 provide the scrolling entry surfaces, and F13 owns shared controls, themes and accessibility.
- Author the canonical mobile OpenAPI operations before dependent backend and app changes. Use the existing generators and check both consumers.
- Use existing form, storage and paging primitives. Two versioned slots are sufficient. Keep the receipt on the installation and let the existing release checks qualify the native behavior.
- Add the PostgreSQL schema through an additive Liquibase changeset using the [F13 lifecycle](../003-shared-quality/plan.md#runtime-data-and-consistency). Deploy the backend before enabling its consumer in the mobile release.

## Implementation

### Publication and preview

- Keep the operator draft in the mounted React Hook Form editor, including prepared local images. Reuse shared fields, image preparation and action feedback. Preview with the actual card or banner renderer. Preserve the editable draft on a failed publish or stale version, and let the operator explicitly retry after correcting or refreshing the published slot.
- Publish or withdraw one slot per transaction. Use a fresh publication UUID on each success and compare the current UUID under optimistic version control. Validate the entire request, image order and destinations, then reuse the existing private object storage and transaction cleanup. Read content in one consistent projection. Apply the server clock to public metadata and image reads.
- Keep the discovery and upload paths in [the contract design](contracts/announcements.md). Add the F12 grant `announcements.manage` to the current account capability projection and Administration entry. Use current-read authorization and locked write authorization even when the editor was previously opened. The authorized settings and publication commands use the operational admission path during maintenance under F12. Include the grant in the mobile command-capability aggregate and the guarded Administration route.

### Ordinary presentation

- Start a shared fresh snapshot read on the first eligible Home or guest Search entry. This read can supply the banner after a direct match. If the startup already started a read, share it with the entry surface. Own the card opportunity above per-account screen state in `apps/mobile/src/app/_layout.tsx`. Wait for the existing initial notification and app-link arbitration. A direct match invalidates a pending presentation and dismisses any shown card without waiting for the receipt write. Ignore late modal callbacks from an invalidated candidate while preserving a receipt already earned. Only the focused, applicable Home or guest Search entry can present a card. Leaving that entry or starting a search, filter or tab change on it abandons the opportunity. Foreground return and Back cannot rearm it.
- Read one installation-local `AsyncStorage` key, independent of the session. A publication counts when the native modal reports `onShow`. Set the in-memory receipt before writing the UUID to disk. A failure to read the marker or the current publication yields ordinary entry. An interruption before the receipt reaches durable storage can allow a later replay. The in-memory receipt keeps the same launch from replaying it.
- Render whole artwork in a common first-image frame measured for the viewport, with a separate optional footer and a shared optional action. Let the body scroll vertically when the footer grows, without resizing the media or moving the close control out of reach. Resolve actions through existing Blockout destinations or validated HTTPS. Load announcement images only when the card is eligible. Use the existing sporting-image transport pattern: ordinary image reads use their public URL, and maintenance bypass uses the authenticated binary read with its explicit admission intent. A failed page keeps its place and uses the existing media fallback. If there is no usable text or action, find usable artwork before opening. Open nothing when none is available.
- Use the existing paged horizontal `ScrollView` pattern, and a single settled page index for the caption and current indicator. Reanimated may derive dot emphasis from scroll progress using the app's reduced-motion preference. Use the themed panel radius and spacing, shared typography, image fallback, `Button` and `IconButton`. Keep the overlaid dots compact with an accessible way to move without a swipe.
- Insert the shared banner at the top of scrolling content on both entry surfaces. Resolve informational and disruption tones through the existing theme status roles. Check the known end before showing either format, and hide an active banner at its known end with a single local expiry timer. Use the same snapshot independently of modal presentation. An overflowing line can make one on-demand pass with pause and resume. Reduced motion and enlarged text keep the complete text readable without depending on motion.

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

Use the [quickstart](quickstart.md) for backend publish/replace/withdraw, permission changes and media-rollback checks, generated client/server compatibility, first presentation and route priority, and actual iOS and Android pager and accessibility behavior. Derive issue work from [tasks.md](tasks.md) after the documentation PR merges.

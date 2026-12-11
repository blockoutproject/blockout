# F15 technical decisions

## Publication and storage

**Decision** — Keep two typed, versioned publication slots in PostgreSQL, and use the application's existing private image storage. The existing mounted form owns the draft.

**Rationale** — Only the current accepted card and banner are needed. One coherent read, one transaction per command and existing asset cleanup cover the required lifecycle.

**Alternatives considered** — Persisted drafts and a publication history would add state for future editing and recovery workflows. F15 needs a draft for the current editing visit and the currently accepted content.

## Presentation receipt

**Decision** — Store one last-presented publication UUID in the app's persistent local storage. Record it when the native modal is shown and keep the presentation guard at the root for the lifetime of the launch.

**Rationale** — The server serves only the current publication and never reactivates a replaced UUID. A bounded local value survives account changes and keeps delivery independent of identity and device registration. A fresh ordinary read is essential for avoiding replay of replaced content. Platform-managed restoration can preserve the local marker. An interruption before storage is recorded can lose the receipt.

**Alternatives considered** — Account or server-side device receipts would require identity and delivery history even for guests. Neither can make native display and durable recording atomic.

## Optional content and expiry

**Decision** — Share one optional read on entry and apply an already-known expiry at ordinary entry and foreground events, as for the F07 inbox.

**Rationale** — Entry stays usable while content is unavailable. A screen held open without further interaction can retain its current banner until the next ordinary event.

**Alternatives considered** — Separate reads would duplicate refresh work for two pieces of the same entry surface. A timer or polling would implement exact disappearance on a stationary screen, beyond the expiry behavior required for a new display.

## Launch destination

**Decision** — Keep the launch opportunity above account-scoped state. Use the resolved app-link destination and the initial response handled by the existing F07 notification lifecycle.

**Rationale** — One owner arbitrates between an optional card and the existing match route, while sign-in or sign-out does not create another opportunity.

**Alternatives considered** — A second link listener or a startup delay would duplicate native navigation decisions and leave additional races.

## Pager

**Decision** — Use the [React Native paged ScrollView](https://reactnative.dev/docs/scrollview#pagingenabled) already used by the app. Use existing Reanimated for small indicator feedback where motion is enabled.

**Rationale** — Native paging is sufficient for a fixed-frame list capped at seven images.

**Alternatives considered** — [React Native Pager View](https://docs.expo.dev/versions/latest/sdk/view-pager/) and [Reanimated Carousel](https://rn-carousel.dev/) can supply paging, with an additional dependency. [Expo UI PagerView](https://docs.expo.dev/versions/v58.0.0/sdk/ui/drop-in-replacements/pagerview/#platform-behavior) has no iOS 16 page snapping.

## Text, visual roles and palette

**Decision** — Use existing panel, spacing, typography, action and theme roles. Treat the footer and accent chosen by the operator as publication values. Use the existing contrast helper to select readable ink. Default to the app theme and expose manual color selection.

**Rationale** — Presentation remains compatible with light and dark modes. The same contrast calculation serves preview and publication.

**Alternatives considered** — Automatic image palette extraction would add processing and another preview state. Theme defaults and manual selection meet the editorial need.

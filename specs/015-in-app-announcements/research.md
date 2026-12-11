# F15 technical decisions

## Publication and storage

**Decision** — Keep two typed, versioned publication slots in PostgreSQL, and use the application's existing private image storage. The existing mounted form owns the draft.

**Rationale** — Only the current accepted card and banner are needed. A single projected read, one transaction per command and ordinary asset cleanup cover the required lifecycle. A server draft, scheduler or a delivery service would introduce a second lifecycle independent of publication.

## Presentation receipt

**Decision** — Store one last-presented publication UUID in the app's persistent local storage. Record it when the native modal is shown and keep the presentation guard at the root for the lifetime of the launch.

**Rationale** — The server serves only the current publication and never reactivates a replaced UUID. A bounded local value survives account changes and keeps delivery independent of identity and device registration. A fresh ordinary read is essential for avoiding replay of replaced content. Platform-managed restoration can preserve the local marker, and an interruption before the write can lose it. A server receipt cannot make native display and durable recording atomic.

## Optional content and expiry

**Decision** — Share one optional read on entry and apply an already-known expiry at ordinary entry and foreground events, as for the F07 inbox.

**Rationale** — Entry stays usable while content is unavailable. A screen held open without further interaction can retain its current banner until the next ordinary event.

## Pager

**Decision** — Use the [React Native paged ScrollView](https://reactnative.dev/docs/scrollview#pagingenabled) already used by the app. Use existing Reanimated for small indicator feedback where motion is enabled.

**Alternatives considered** — [React Native Pager View](https://docs.expo.dev/versions/latest/sdk/view-pager/) and [Reanimated Carousel](https://rn-carousel.dev/) can supply paging, with an additional dependency. [Expo UI PagerView](https://docs.expo.dev/versions/v58.0.0/sdk/ui/drop-in-replacements/pagerview/#platform-behavior) has no iOS 16 page snapping. The built-in pager is sufficient for a fixed-frame list capped at seven images.

## Text, visual roles and palette

**Decision** — Use existing panel, spacing, typography, action and theme roles. Treat the footer and accent chosen by the operator as publication values. Use the existing contrast helper to select readable ink. Default to the app theme and a small editable palette. Keep that path available independently of image-derived colors.

**Rationale** — Presentation remains compatible with light and dark modes. Keeping palette suggestions outside the required path lets publication and preview operate with the existing app stack.

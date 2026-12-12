# Feature Specification: In-app announcements

**Feature Branch**: `docs/in-app-announcements`

**Created**: 2026-12-10

**Status**: Draft

**Input**: Give authorized operators a way to publish editorial announcements and temporary notices for guests and signed-in people. [Blockout #20](https://github.com/blockoutproject/blockout/issues/20).

## User Scenarios & Testing

### User Story 1 - Publish and withdraw a message (Priority: P1)

As an authorized operator, I want to prepare and preview a message, then decide when it goes live or comes down.

**Why this priority**: Operators need to communicate in the app between releases and retain control over what people see.

**Independent Test**: Preview a carousel announcement and a banner, publish both, then replace or withdraw one. Repeat a publication attempt without the necessary permission.

**Acceptance Scenarios**:

1. **A01** — **Given** a published message and a draft of the same format, **when** an authorized operator edits and previews the draft, **then** the preview shows the draft content in its selected format and the live content stays as published. (FR-001, FR-002)
2. **A02** — **Given** both formats are active, **when** an authorized operator explicitly publishes a replacement for one format, **then** it takes effect immediately, supersedes the old message of that format, and leaves the other format active. If the confirmed target was replaced in the meantime, the newer publication stays in effect. Withdrawing the replacement does not bring back its predecessor. (FR-003)
3. **A03** — **Given** a valid publication or withdrawal command, **when** an operator lacks the current permission or the command is rejected, **then** it leaves the current publication in effect. If a command fails or its result cannot be confirmed, the operator keeps the draft for another explicit submission. (FR-001, FR-002)
4. **A04** — **Given** both formats are active and only one has a configured end, **when** that end is reached, **then** a subsequent display omits it. The other, published without an end, remains eligible until withdrawn or replaced. A remote withdrawal is reflected by the next successful ordinary read. (FR-003, FR-004)
5. **A13** — **Given** a card draft, **when** the operator adds, removes or reorders images, chooses a text setting, and adjusts its colors, **then** the preview shows each whole image in draft order in the common media frame, with the overlaid indicator, footer text, action and colors as applicable. An image-only draft can be published, and a draft with no image or more than seven images is rejected with a field-level explanation. (FR-002, FR-011, FR-012, FR-013, FR-014, FR-015)

---

### User Story 2 - See a relevant announcement once (Priority: P1)

As a guest or signed-in person, I want to read or immediately dismiss an occasional announcement and keep the path I chose into Blockout.

**Why this priority**: A one-time message can make a new feature or editorial update discoverable while a direct match opening retains priority.

**Independent Test**: Publish an image-only card and a carousel in turn. Exercise ordinary launch, carousel navigation, direct match opening and subsequent launches on the same and a fresh installation.

**Acceptance Scenarios**:

1. **A05** — **Given** an unseen active announcement is available during an ordinary launch, **when** a signed-in person reaches Home or a guest reaches the main Search screen, **then** the card is automatically presented once after the ordinary entry is resolved. Closing it from any page returns to that screen immediately. An available action opens its stated destination. (FR-005, FR-006, FR-008)
2. **A06** — **Given** the installation recorded the announcement's presentation, **when** the person relaunches, signs in or signs out on that installation, **then** the same publication does not appear again. A new publication can appear at the next eligible launch. A fresh installation can see only the currently active publication. (FR-003, FR-008)
3. **A07** — **Given** a pending or currently presented announcement, **when** a system link or notification opens a match, **then** the match destination takes priority at cold or warm entry. An unseen card skipped for the direct opening stays eligible at a future ordinary launch while active. A card already shown before a warm opening stays counted as presented. Returning from the match does not open a card. (FR-004, FR-006, FR-007, FR-008)
4. **A08** — **Given** no current announcement state can be read during entry, or the person leaves the entry screen before the announcement can appear, **when** the person continues using the app, **then** the ordinary journey remains usable and a later read does not open an announcement over that journey. (FR-006, FR-007)
5. **A09** — **Given** artwork or the action destination is unavailable, **when** the card is eligible, **then** any available text and action remain usable and an unavailable action is omitted. If a carousel page loses its artwork, its place in the sequence is preserved. If the card has no usable content, the person proceeds to the entry screen. (FR-005, FR-007, FR-011)
6. **A14** — **Given** a published carousel, **when** a person moves forward or backward by swipe or the accessible equivalent, **then** the sequence opens on the first image, the displayed image frame keeps the same width and height on every page, and the dots overlaid at the bottom center of the image highlight the current page. The carousel stops at either end. The optional action remains the same on every page, and closing on the first page counts as one presentation of the publication. (FR-005, FR-008, FR-011, FR-013, FR-014)
7. **A15** — **Given** a card with optional footer fields, **when** the person views an image, **then** any title, secondary text and action appear in the footer below the image. Shared text remains the same on every page, and per-image text follows the active image. A missing field takes up no space. With all three fields absent, a carousel still shows the dots. A single-image card in that case shows only the artwork and close control. (FR-005, FR-012, FR-013, FR-014)

---

### User Story 3 - Read a notice in the ordinary screen (Priority: P2)

As a guest or signed-in person, I want a short current notice I can read alongside the app content and scroll past.

**Why this priority**: A reminder or service notice can stay visible at the entry point without taking over navigation.

**Independent Test**: Publish a short banner. Check Home as a signed-in person and the main Search screen as a guest, including scrolling, coexistence with a card and removal.

**Acceptance Scenarios**:

1. **A10** — **Given** an active banner is available to the app, **when** a signed-in person visits Home or a guest visits the main Search screen, **then** the same short message and published tone are present in a slim, full-width banner at the top of the scrolling content of the applicable screen. An overflowing line can be revealed on demand, paused and resumed, and stops at the end. The person can scroll past the banner and find it again at the top while it remains active. (FR-009)
2. **A11** — **Given** both formats can appear, **when** the person closes the announcement card, **then** the active banner is still available in the ordinary screen. After expiry, the banner is absent on the next entry or foreground return. After withdrawal it is absent on the next successful read. The ordinary screen remains usable when the banner is unavailable. (FR-003, FR-004, FR-007, FR-009)
3. **A12** — **Given** either format is displayed with enlarged text or reduced motion, **when** the person reads it or uses the applicable controls, **then** essential content and actions remain usable under the shared platform requirements. An overflowing banner is readable as stationary text. Card artwork retains its text alternative, and carousel pages can be selected without a swipe. (FR-010)

---

### Edge Cases

- A maintenance, required-update or unavailable-access screen takes precedence over both formats under F12.
- A return to the foreground or a Back action is not a new occasion to present a card. A previously skipped card that expires or is withdrawn does not appear on the next launch.
- A remote change to the publication does not force the app to dismiss an announcement card that is already open.

## Requirements

### Functional Requirements

- **FR-001**: An operator with the current permission to manage announcements MUST be able to prepare, preview, publish, replace and withdraw either format from administration. Each protected action MUST apply current authorization under [F12](../013-administration-app-configuration/spec.md#permissions-and-assignment). Guest and ordinary account access to published content grants no editing right.
- **FR-002**: The operator MUST be able to preview a draft in its selected format before publishing it. A card preview MUST show the complete artwork in the common media frame and any overlaid indicator and footer content on each page in draft order. Draft edits and previews MUST remain private to authorized operators and MUST leave the published content in effect. A definitive command failure MUST preserve the draft and the last accepted publication. An unconfirmed response MUST leave the draft available for a later explicit command.
- **FR-003**: The application MUST allow at most one active card and one active banner. Publishing takes effect immediately upon acceptance and any replacement MUST be explicit. Withdrawal or replacement ends the previous publication. Explicitly publishing the same content again creates a new publication and a separate occasion for presentation.
- **FR-004**: A publication MAY have an end date and time. A publication without an end remains eligible until withdrawn or replaced. A known expiry MUST exclude the message from any new display. A banner already visible on a stationary screen may remain until the next ordinary read, entry or foreground return. The next successful ordinary read MUST reflect confirmed withdrawal or replacement. The application does not promise to remove content from an already-open screen before that read.
- **FR-005**: The close action MUST be immediately available at the top of the card on every page. The card MAY provide one named action for the whole publication that opens a sporting detail, the existing Blockout Pro entry or an external HTTPS destination. The action label and destination MUST be present together. Omit an action whose destination is known to be unavailable to the current person. Unavailable artwork MUST preserve available text, action and page order. When there is no usable artwork, text or action, the app MUST skip the card.
- **FR-006**: When an active card is available during an ordinary launch and has not been presented on this installation, the app MUST present it automatically after the initial destination is resolved and while the person is still on the entry screen. This applies to Home for signed-in people and the main Search screen for guests. An admitted direct match opening from a link or notification MUST take priority at cold or warm entry and MUST NOT count an unpresented card as presented. An unseen card skipped for the match waits for the next eligible ordinary launch.
- **FR-007**: Opening and using the app MUST NOT depend on reading an announcement or banner. A failed or unavailable message read MUST leave the ordinary screen usable. An ordinary launch that has passed its one opportunity MUST NOT present a card later during navigation. Existing [F12 admission rules](../013-administration-app-configuration/spec.md#maintenance-and-access-control), [F03 exact sporting destinations](../007-sporting-consultation/spec.md#functional-requirements) and [F07 direct notification routing](../011-notifications-delivery/spec.md#restrictions-and-boundaries) apply.
- **FR-008**: A card MUST be shown at most once per installation per publication. It counts when the card is first presented, regardless of how many carousel pages are viewed. An interruption before the installation durably records the presentation may allow it to reappear on a later launch. Signing in or out MUST NOT renew presentation eligibility. A different or reinstalled instance may see the currently active card. The application MUST NOT replay previously replaced, withdrawn or expired publications.
- **FR-009**: When an active banner is available to the app, it MUST show the same short text in a slim, full-width banner at the top of the scrolling content on Home for signed-in people and on the main Search screen for guests. At standard text size the banner uses one line, with text as its only content. It MUST scroll with the content and remain independently available when an announcement card is dismissed. An operator MUST be able to choose an informational or disruption tone. If the single line overflows, the person MUST be able to start and pause a horizontal reveal that stops at the end. Enlarged text and reduced motion MUST keep the full message readable in a stationary layout. Removing the banner from circulation is an operator action or the result of its configured end. The banner has no individual dismissal control.
- **FR-010**: Both formats MUST follow [F13 shared language and accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity), including readable essential text and reachable applicable controls. Essential information conveyed by an image MUST have a text alternative. Carousel navigation MUST expose the current page and allow navigation without swiping.
- **FR-011**: A card MUST contain one to seven ordered images. The operator MUST be able to add, remove and reorder images before publication. Portrait, square and landscape artwork MUST be supported.
- **FR-012**: Title and secondary text MUST be independently optional. For a carousel, the operator MUST choose either one shared pair for the publication or a separate pair for each image. Both fields MUST use the same setting. An empty field in a page-specific pair stays empty.
- **FR-013**: The card MUST display each image in full, preserving its proportions, with any title, secondary text and action in a separate footer. The first image MUST determine the carousel media frame within the space available on the device. Every page MUST use that frame at the same width and height, including when source images have different proportions. Optional text and action fields MUST consume space only when displayed.
- **FR-014**: A card with two or more images MUST open at the first page and provide manual paging in order. A compact row of closely spaced dots MUST overlay the bottom center of the image, inside the media frame. The indicator MUST stay legible over the artwork, distinguish the current page and remain visible when the footer has no text or action. The sequence stops at either end. A single image has no page indicator or paging controls.
- **FR-015**: The operator MUST be able to adjust the footer surface and the action accent. The preview and published card MUST present readable text and controls with the chosen colors. A usable default palette MUST be available before the operator makes any adjustments. The approved palette applies to the whole publication.

### Key Entities

- **Draft**: Prepared content in one of the two formats, available to an authorized operator for editing and preview.
- **Publication**: A card or banner made available by an explicit publication command. It has a distinct identity and may have an end.
- **Card page**: An ordered image and its optional page-specific title and secondary text. The publication owns the palette, text setting and optional shared action.
- **Presentation**: A card actually shown on an installation for one publication. A banner does not consume this one-time opportunity.

## Success Criteria

### Measurable Outcomes

- **SC-001**: In A01-A04 and A13, each successful command affects only the intended format. Preview changes and rejected commands produce zero changes to live content.
- **SC-002**: In A05-A09, the same card appears at most once per installation and publication when the presentation receipt is retained. Cold and warm direct match openings show the requested destination without an announcement interposed. Ordinary navigation remains usable when the publication is unavailable. In A14-A15, the overlaid dots track the active page without the media frame changing size, configured text appears in the separate footer, and a single publication action remains available as configured.
- **SC-003**: In A10-A12, one banner is shown on each applicable entry screen while active, if available. The card and banner remain independently usable, ended or withdrawn messages stop appearing under FR-004, and shared accessibility requirements apply to both formats.

## Assumptions

- F15 uses the [F13 platform scope](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) for supported iOS and Android phones.
- The initial scope covers Blockout communications and editorial recommendations selected by Blockout. Paid third-party placements are outside this scope. The existing [Pro advertising promise](../006-pro-subscriptions/spec.md#functional-requirements) applies.
- The publication is available to guests and signed-in people, independently of their follows or Pro status. [F04 Search](../008-search-discovery/spec.md#cross-feature-dependencies) and [F06 Home](../009-following-personal-feed/spec.md#cross-feature-dependencies) retain their ordinary journeys.
- Publication and withdrawal are operator actions. This scope uses one optional end time per publication and does not add scheduled starts, delivery history, campaign analytics, or a new type of push or inbox entry.

# Feature Specification: In-app announcements

**Feature Branch**: `docs/39-in-app-announcements`

**Created**: 2026-12-12

**Status**: Draft

**Input**: F15, [issue #39](https://github.com/blockoutproject/blockout/issues/39). Let Blockout share a single announcement with everyone in the app. People can read it, act on it or return to their activity. Operators can prepare the next message, verify what is live and review past results.

## User Scenarios & Testing

### User Story 1 - Prepare and publish an announcement (Priority: P1)

As an authorized operator, I can prepare a new message without disturbing the current one and check what readers will see.

**Why this priority**: Publishing a service update or promoting a volleyball camp should take the same steps.

**Independent Test**: With a camp announcement live, prepare a second announcement, leave and return, preview it, then replace the camp announcement. Verify in administration that the live announcement matches the preview and no saved draft remains.

**Acceptance Scenarios**:

1. **Given** a guest, a regular member, an unrelated administrator and an authorized operator, **When** each attempts to manage announcements, **Then** only the operator can access the draft, publishing controls and results. Revoking the permission removes that access.
2. **Given** an active announcement, **When** an operator saves a draft and another authorized operator resumes it, **Then** the draft retains its content and the active announcement remains unchanged. Discarding the draft also leaves the publication intact.
3. **Given** two images, **When** the operator changes their order and previews shared wording or separate wording for each image, **Then** each image has the intended text and optional title. The same link, label and sponsor attribution apply throughout. Without a custom label, the action reads “En savoir plus”.
4. **Given** a prepared draft and an active announcement, **When** the operator cancels replacement, **Then** both remain unchanged. **When** the operator confirms replacement, **Then** the draft becomes the only active announcement immediately. The operator can verify its content, audience and optional end independently of any draft.
5. **Given** a text-only message without a link or end date, **When** the operator publishes it, **Then** the operator can verify that the live message has no external action or end date.
6. **Given** missing required text, an invalid link or an end that has passed, **When** the operator tries to publish or correct an announcement, **Then** they can fix the input without losing the saved draft or changing the published content.

---

### User Story 2 - Read, dismiss and revisit an announcement (Priority: P1)

As someone checking a score, I can dismiss an announcement straight away and return later to follow its link.

**Why this priority**: People need direct access to matches even when Blockout has news to share.

**Independent Test**: With a known announcement live, compare what a guest, a free member and a Pro member see with the published content. Exercise normal launches, direct match openings, foreground returns and voluntary visits.

**Acceptance Scenarios**:

1. **Given** an unseen active announcement and discovery completed or skipped on an earlier launch, **When** a member starts on Home or a guest continues to Search, **Then** the published content opens over that destination. An announcement without a link shows no external action. Immediate dismissal leaves the destination usable.
2. **Given** a displayed announcement, **When** the person relaunches, signs in, switches accounts or signs out on that installation, **Then** the announcement remains available on request without another automatic opening.
3. **Given** first discovery, sign-in, an access restriction or a match opened by link or notification, **When** the app starts, **Then** the intended journey proceeds without an announcement interrupting it, even later in that session. An unseen publication remains eligible at a later normal launch while active.
4. **Given** an unseen announcement, **When** someone reads it voluntarily before the next normal launch, **Then** it no longer opens automatically on that installation.
5. **Given** a sponsored announcement with several images, **When** a reader browses them, **Then** the sponsor and commercial nature remain clear. The reader can report the content without visiting the external site. Only choosing the common action opens that site. A failed opening allows retry or dismissal.
6. **Given** an automatic opening for a free member, **When** the member visits nine eligible sporting pages, reopens the announcement voluntarily and visits a tenth page without restarting the app, **Then** only the tenth offers an interstitial opportunity. A Pro member following the same journey encounters none.
7. **Given** no active announcement, unavailable content or an announcement arriving after navigation has begun, **When** a person uses the app, **Then** the app remains usable without interruption. If only an image fails, the text, sponsorship, action and dismissal remain usable.

---

### User Story 3 - Correct or end a publication (Priority: P1)

As an operator, I can fix the registration link without showing the announcement again to everyone, then withdraw it when the camp fills up.

**Why this priority**: People need accurate information and operators need to verify when an offer has ended.

**Independent Test**: Correct an active announcement while another draft exists. Compare an installation that saw the original with one that did not. Exercise withdrawal, expiry and replacement separately.

**Acceptance Scenarios**:

1. **Given** a live announcement the operator has personally dismissed and a separate draft, **When** the operator corrects the live link, **Then** the operator can verify the correction in administration and the next public consultation shows the corrected link. Previous viewers receive no repeat opening. The draft, original publication date and totals remain unchanged.
2. **Given** an optional end, **When** the operator changes or removes it, **Then** the previous end no longer stops publication. Withdrawal or reaching the current end removes the announcement from the next public consultation. The operator can verify the outcome and resume any saved draft.
3. **Given** a replacement that ends, **When** someone checks again, **Then** neither publication returns. Publishing another announcement starts new totals and makes that announcement eligible for automatic display.
4. **Given** a change whose outcome is unknown, **When** the operator checks the publication and the check fails, **Then** the operator sees that verification failed. A new check shows the current publication or its confirmed absence without repeating the change.

---

### User Story 4 - Review results by publication date (Priority: P2)

As an operator, I can find the camp announcement by its cover and report the results after it ends.

**Why this priority**: A partner can ask for results after another announcement has taken its place.

**Independent Test**: Publish two successive announcements on the same day. Compare their individual totals before and after each ends.

**Acceptance Scenarios**:

1. **Given** an administrative preview, one automatic display, several image changes, one voluntary opening and two link presses (a failed opening and a successful retry), **When** the operator checks the results, **Then** the summary shows one automatic display, one voluntary opening and two clicks.
2. **Given** an announcement spanning two months, **When** the operator browses the calendar, **Then** its first image marks only the original publication day. Its summary gives the label, actual publication period and totals for the whole publication.
3. **Given** two publications on one day, one without an image, **When** the operator selects that day, **Then** both summaries are distinguishable and accessible. The public can still access only the active announcement.

---

### Edge Cases

- If another operator changes a draft after preview, confirming publication must never silently publish unseen changes. A correction or withdrawal meant for an ended announcement must not affect its replacement.
- If an operation fails, the operator keeps their input in the open editor. A lost response proves neither success nor failure. Operators can check the actual publication separately.
- An announcement that expires before presentation must not open. A skipped or failed presentation consumes no opening.
- Removing a link preserves earlier clicks. Returning from the external site and moving between images do not count as new openings.
- A separate installation can show the same publication independently. Reinstallation may allow another presentation.

## Requirements

### Functional Requirements

- **FR-001**: Only operators authorized under [F12](../013-administration-app-configuration/spec.md#permissions-and-assignment) may manage announcements and see results. They share one saved draft and at most one active announcement.
- **FR-002**: Operators MUST be able to save, resume, edit, discard and preview the draft independently of the live announcement. Preview MUST show the content in order, action, sponsor attribution, audience and optional end. Preview cannot consume a public opening or change totals or ad frequency.
- **FR-003**: A publication MUST have nonblank text. A title and images are optional. Operators can add, remove and order images. Several images can share the same text and optional title or each have their own required text and optional title.
- **FR-004**: A publication MAY have one external web link with an editable label shared across all images. Without a link, omit the action. Validate the link and required content on publication and correction. Only a deliberate press may open the destination.
- **FR-005**: Operators MUST be able to name a sponsor and MUST do so for sponsored content. Apply [F11 sponsorship requirements](../004-advertising-privacy-legal/spec.md#entitlements-and-advertising-choices) throughout the announcement. Readers can use [F10 support](../012-reports-feature-suggestions/spec.md#access-request-type-and-context) to report inappropriate content.
- **FR-006**: Publishing MUST immediately make the operator's confirmed content available and consume the published draft. Replacing an active announcement requires confirmation and ends the previous publication at the same time. There is no scheduled start, queue or automatic revival.
- **FR-007**: Operators MUST be able to correct a live publication independently of the next draft. A correction keeps the original publication date, totals and previous displays. A new publication starts with zero totals and is eligible for automatic display on each installation.
- **FR-008**: Operators MUST be able to set an optional future end, change or remove it while active and withdraw at any time. Without an end date, publication continues until withdrawal or replacement. After any end, subsequent consultations MUST exclude that announcement.
- **FR-009**: Operators MUST be able to verify current public content, audience and end independently of any draft or their personal viewing state, or confirm that nothing is active. A refused change leaves the last accepted state intact. Apply [F13 feedback and recovery](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) to failed reads, validation and changes.
- **FR-010**: The same announcement MUST be available to everyone with ordinary access, including guests and members with free, paid Pro, gifted Pro or unresolved status. There is no audience configuration, personal targeting, push or [F07 sporting inbox](../011-notifications-delivery/spec.md#restrictions-and-boundaries) entry.
- **FR-011**: On a normal launch into Home or Search, Blockout MUST automatically open the active announcement over that destination once per installation, subject to FR-012. This includes [guest continuation](../005-accounts-identity/spec.md#sessions-and-isolation) on a launch without discovery. Any public display, including voluntary access, suppresses further automatic openings of that publication across account changes.
- **FR-012**: Announcements MUST NOT delay entry, cover [F12 access restrictions](../013-administration-app-configuration/spec.md#maintenance-and-access-control) or interrupt [F14 discovery](../014-v1-v2-transition/spec.md#common-discovery-and-sign-in), sign-in, a direct destination or an activity already in progress. Skip automatic presentation for that launch if the announcement is unavailable or another interaction takes precedence. Returning from the background or navigating within the app never triggers it.
- **FR-013**: People MUST be able to dismiss immediately, browse the ordered content, choose the optional action and voluntarily reopen the active announcement. Preserve the underlying journey. A failed link opening permits retry or dismissal. An unavailable image must leave the message and controls usable.
- **FR-014**: Automatic display MUST start the [F11 advertising interval](../004-advertising-privacy-legal/spec.md#advertising-actions-and-frequency). Voluntary access and link presses leave it unchanged. [F09](../006-pro-subscriptions/spec.md#entitlements-and-states) owns the Pro benefit.
- **FR-015**: Count public automatic displays, voluntary openings and external link clicks separately per publication. Count a display only when the message becomes visible, once per opening. An opening requested by the reader counts as voluntary even on first viewing. Each deliberate link press counts once regardless of destination success. Administrative checks and previews do not count.
- **FR-016**: Operators MUST see the three aggregate totals for live and ended announcements. Do not track individual viewers, infer unique reach, attribute registrations or provide daily breakdowns. A counting failure must not block reading, dismissal or navigation.
- **FR-017**: The administrative calendar MUST group summaries by original publication day. Each summary retains the first image as cover when available, a label, the actual publication period and the three totals. Every same-day publication remains accessible even without a cover. There is no public archive.

### Key Entities

- **Draft**: The unpublished preparation that operators can resume.
- **Publication**: One announcement with ordered content, an optional common action and sponsor, and one period of public availability. Corrections belong to the same publication.
- **Publication summary**: The operator's record of the period, identifying label, optional cover and aggregate results.

## Success Criteria

### Measurable Outcomes

- **SC-001**: In Story 1, saving, previewing, cancelling, discarding and rejected changes make zero public changes. Confirming replacement leaves exactly one active announcement matching the confirmed content. None of the unauthorized users can access the draft, publishing controls or results.
- **SC-002**: In Story 2, the first eligible launch shows the unseen announcement once. No account change or excluded journey causes another automatic opening. Dismissing it restores the original destination. Both content modes preserve the common action and sponsor attribution when supplied.
- **SC-003**: In Story 3, a correction causes zero repeat automatic displays and preserves all three totals. No ended announcement is available at the next public consultation.
- **SC-004**: In Story 4, the controlled sequence yields exactly one automatic display, one voluntary opening and two clicks. Both same-day summaries are retrievable on their publication date and neither is duplicated on later dates.
- **SC-005**: After automatic display, an eligible free user who continues without restarting the app encounters zero interstitial opportunities on the next nine eligible navigations and the first opportunity on the tenth. A voluntary opening leaves the interval unchanged. On a cold restart, the same announcement does not open automatically and no advertising interval carries over under [F11 FR-006](../004-advertising-privacy-legal/spec.md#advertising-actions-and-frequency). Pro members encounter zero navigation interstitials.

## Assumptions

- Changes apply at the next consultation. Withdrawal does not guarantee immediate removal from a screen already open on a disconnected device.
- The default link label is “En savoir plus”. The calendar groups publications by Paris date. Each entry uses the first message's title or opening words as its label. The final label and cover reflect the last published correction.
- [F13](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) governs French content, accessibility and shared interactions. The location for voluntary access remains part of [design review](../../.specify/memory/constitution.md#iii-design-review).

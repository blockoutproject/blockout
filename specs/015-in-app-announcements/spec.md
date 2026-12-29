# Feature Specification: In-app announcements

**Feature**: `015-in-app-announcements`

**Created**: 2026-12-12

**Status**: Functional baseline for review. [Tasks](tasks.md) track delivery and verification.

**Input**: F15, [In-app announcements](../../README.md#specifications). Show one announcement at a time to everyone in Blockout. Readers can reopen it from Profile while it is active. Operators can prepare messages in advance, verify what is live and review past results.

## Clarifications

### Session 2026-12-12

- Q: How precise are publication dates? → A: Choose dates in Paris time. The last day is included.
- Q: Which draft survives concurrent edits? → A: The last successful save replaces the shared draft.
- Q: Can an operator save images before adding text? → A: Yes, an incomplete draft can be saved.
- Q: How does an operator declare sponsorship? → A: Entering the sponsor's name identifies the entire announcement as sponsored.

### Session 2026-12-16

- Q: What if the announcement arrives after the reader starts navigating? → A: Show it as soon as it arrives over the current screen, even after a tap or a change of destination. Never hold up navigation or wait for images.
- Q: Which checks can open a publication automatically, and what prevents a repeat? → A: Every ordinary check, including a return to the foreground. Only a visible automatic display counts toward the limit of one per publication per installation for all readers.

## User Scenarios & Testing

### User Story 1 - Prepare, publish or schedule an announcement (Priority: P1)

As an authorized operator, I can prepare a message, preview it and choose when readers will see it.

**Why this priority**: Publishing a service update or promoting a volleyball camp should take the same steps.

**Independent Test**: Save and resume an unfinished message, preview the completed version, publish it today and schedule two more. Verify the live content and future dates in administration.

**Acceptance Scenarios**:

1. **Given** a guest, a regular member, an unrelated administrator and an authorized operator, **When** each attempts to manage announcements, **Then** only the operator can access the draft, schedule, publishing controls, history and results. Revoking the permission removes that access.
2. **Given** an active announcement, **When** one operator saves five photos without titles or supporting text and another resumes the draft, **Then** all five photos are available. A sixth photo cannot be added and the five remain in place. If both edit the draft, the last successful save determines its full contents. Saving or discarding it leaves the live and scheduled announcements unchanged.
3. **Given** two images, **When** the operator changes their order and previews shared or separate wording, **Then** each shows its intended title and any supporting text. The preview matches the reader, including the inactive button’s appearance. Closing it restores the unsaved edits. Entering a sponsor's name identifies the sponsorship on both images.
4. **Given** a complete draft starting today and an active announcement, **When** the operator cancels replacement, **Then** both remain unchanged. **When** the operator confirms a valid replacement, **Then** the previous publication ends immediately, the new one matches the preview and the saved draft is cleared.
5. **Given** three complete messages prepared in succession for June 10–12, June 13 alone and June 15–16, **When** the operator schedules each before June 10, **Then** each confirmation clears the draft. At midnight in Paris on June 13, the second replaces the first. No announcement is active on June 14. The third starts at midnight on June 15.
6. **Given** a missing or blank shared title, a missing or blank title on any individually worded image, a missing date, reversed dates or an incomplete web address, **When** the operator tries to publish, schedule or save a correction, **Then** the operator can fix the input without changing the saved draft, active announcement or schedule.
7. **Given** an announcement active on June 10 and another starting June 13, **When** an operator tries to publish a replacement on June 10 ending June 13, **Then** Blockout identifies the overlap and keeps the current publication, draft and future announcement intact. Ending the replacement on June 12 permits confirmation.
8. **Given** a draft with a title, no supporting text or images, both dates set to today and a complete HTTP or HTTPS link, **When** the operator publishes while the site is unavailable and nothing else is active, **Then** the message goes live immediately with the supplied link. A web address without a scheme or host is refused.
9. **Given** a title alone, **When** the operator previews it, **Then** the button reads “Compris”. Adding a link changes the default to “En savoir plus”. After saving and reopening, removing the link restores “Compris”. A custom label survives either change, even if it matches a default. Clearing it restores the current default.

---

### User Story 2 - Read, dismiss and revisit an announcement (Priority: P1)

As someone checking a score, I can dismiss an announcement straight away and return later to follow its link.

**Why this priority**: People need direct access to matches even when Blockout has news to share.

**Independent Test**: With a known announcement live, compare what a guest, a free member and a Pro member see with the published content. Exercise normal launches, direct match openings, foreground returns and voluntary visits.

**Acceptance Scenarios**:

1. **Given** an active announcement due for automatic display, **When** a member starts on Home or a guest continues to Search, **Then** navigation proceeds immediately and the message opens as soon as it is available. Without a link, pressing the common button dismisses the card just like the close control, leaving the destination usable and recording no click.
2. **Given** an announcement already shown automatically, **When** a person relaunches, signs in, changes accounts or signs out on that installation, **Then** they can reopen it from the Profile header while it remains active. It does not open automatically again. Guests and members have the same shortcut, including while account details are loading or unavailable.
3. **Given** discovery, sign-in, an access restriction or a native prompt already on screen, **When** an announcement is due, **Then** it waits until ordinary content is visible and the prompt is closed. At startup the announcement takes priority over optional prompts that have yet to open.
4. **Given** a replacement publication found when someone taps the megaphone, **When** they read it first by choice, **Then** that opening counts as voluntary. The next ordinary check still opens it automatically if active.
5. **Given** a sponsored announcement with several images, **When** a reader browses them, **Then** the sponsor and commercial nature remain clear. There is no report action on the announcement. After dismissal, guests and members can ask for help from Profile without visiting the external site. Only pressing the common action opens that site. If opening the link fails, the reader sees the error on the announcement and can retry or dismiss it.
6. **Given** an automatic opening for a free member, **When** the member visits nine eligible sporting pages, reopens the announcement voluntarily and visits a tenth page without restarting the app, **Then** only the tenth offers an interstitial opportunity. A Pro member following the same journey encounters none.
7. **Given** a pending announcement check, **When** the reader taps, scrolls or opens a match before the response arrives, **Then** an eligible message opens over the current screen on arrival. Dismissal restores that screen and position, including after a direct link or notification. While an image loads or if it fails, the title, any supporting text, sponsorship, button and dismissal remain usable.
8. **Given** an open announcement, **When** an operator changes its link or the publication ends, **Then** the reader can still follow the original link until dismissal. That press counts for the original publication. The next consultation shows only the current active content, if any.
9. **Given** several images with different proportions, **When** the reader swipes horizontally on an image or uses the gallery arrows, **Then** the image and its wording change together without closing the card or cropping an image. With large text or a long title the arrows remain accessible and the reader can scroll through the content.
10. **Given** an open card, **When** the reader uses the close control, taps outside, goes back or swipes the card in any direction outside a gallery or scrolling gesture, **Then** the card closes immediately without opening a link or recording a click. The reader returns to the same place.
11. **Given** a match open in the background, **When** the reader returns to the foreground after a new publication goes live, **Then** it opens automatically over the match. Returning again after dismissal shows no repeat. A new publication can open in the same session.

---

### User Story 3 - Manage scheduled and live announcements (Priority: P1)

As an operator, I can change a future announcement, fix a live registration link or withdraw an offer when the camp fills up.

**Why this priority**: People need accurate information and operators need to verify when an offer has ended.

**Independent Test**: With a draft, a live announcement and two scheduled announcements, correct the live message, reschedule one future message and cancel the other. Check the effect of withdrawal, expiry and replacement separately.

**Acceptance Scenarios**:

1. **Given** a live announcement the operator has personally dismissed and a separate draft, **When** the operator corrects the live link, **Then** the operator can verify the correction in administration and the next public consultation shows the corrected link. The correction preserves automatic display eligibility, the draft, original publication date and totals.
2. **Given** a live announcement followed by a scheduled one, **When** the operator tries to extend the active period into the next, **Then** the change is refused. A valid end date change or early withdrawal leaves the next start unchanged.
3. **Given** a replacement that ends, **When** someone checks again, **Then** neither publication returns. Publishing another announcement starts new totals and makes that announcement eligible for automatic display.
4. **Given** an operator saving a change, **When** the response is lost, **Then** the editor shows the usual error and keeps the input and selected images available for correction or manual resubmission without a prior check. Refreshing the overview shows the current publication or its absence and the schedule, or reports a read failure. Refresh never repeats the change.
5. **Given** two scheduled announcements, **When** the operator edits the first and cancels the second before either starts, **Then** only the edited message goes live on its revised dates. The cancelled one never appears to readers or in publication history.

---

### User Story 4 - Review past announcements and results (Priority: P2)

As an operator, I can find a past announcement in a private list and report its results.

**Why this priority**: A partner can ask for results after another announcement has taken its place.

**Independent Test**: Compare a publication spanning two months with two that ended on the same day. Check their order, actual periods and separate totals.

**Acceptance Scenarios**:

1. **Given** an administrative preview, one automatic display, several image changes, one voluntary opening and two link presses (a failed opening and a successful retry), **When** the operator checks the results, **Then** the summary shows one automatic display, one voluntary opening and two clicks.
2. **Given** an announcement spanning two months, **When** it ends, **Then** the history lists it once with its shared title or the first image’s title, first image if available, actual publication period and totals for the whole publication.
3. **Given** an announcement replaced by a title-only message that is withdrawn later the same day, **When** the operator opens the history, **Then** the title-only message comes first. The earlier publication's period ends at the actual replacement time. Readers have no access to the list.

---

### Edge Cases

- A later draft save may overwrite earlier edits. Publishing or scheduling must never silently use changes the operator did not confirm. A correction or withdrawal meant for an ended publication cannot affect its replacement.
- A failed change keeps the authorized operator's input in the open editor. A lost response proves neither success nor failure. A later read shows current state only. A failed refresh after an acknowledged save does not undo that save.
- A scheduled publication becomes eligible on the next ordinary check. Skip a message that the latest check no longer reports as active or whose end has passed before presentation. A skipped or failed presentation consumes no opening.
- Removing a link preserves earlier clicks. A link press from a still-open message counts for the publication the reader sees, even after replacement. Returning from the external site and moving between images do not count as new openings.
- Each installation operates independently. Reinstallation or loss of the local record can allow a repeat. On upgrade, older versions cannot distinguish voluntary from automatic openings, so the active publication may appear automatically once more.

## Requirements

### Functional Requirements

- **FR-001**: Only operators authorized under [F12](../013-administration-app-configuration/spec.md#permissions-and-assignment) may manage announcements, view the schedule or see history and results. They share one draft, may schedule several announcements and may have at most one active publication.
- **FR-002**: Operators MUST be able to save, resume, edit, discard and preview the shared draft independently of live and scheduled announcements. A draft can be incomplete. The last successful save replaces the shared draft. Preview MUST look like the public card, including the sponsor and common button. The button is inactive in preview. Keep audience, dates and management actions outside the card. Closing the preview preserves unsaved edits. Preview cannot consume a public opening or change totals or ad frequency.
- **FR-003**: Publishing, scheduling and correcting an announcement require a nonblank title. Supporting text and images are optional. A shared title alone is sufficient wording, with or without images. In individual mode each image MUST have its own nonblank title and may have supporting text. Operators can add, remove and reorder up to five images, including in an incomplete draft. Individual wording moves with its image.
- **FR-004**: Every announcement MUST keep one common button visible at the bottom of the card while scrolling content or changing images. Without a link it reads “Compris” by default, has no arrow and closes the card. With a link it reads “En savoir plus” by default, shows an arrow and opens the destination only on a deliberate press. Accept a complete HTTP or HTTPS address with a host without checking site availability. Operators can customize the label in either case. An absent or blank label follows the current default, including after edits. An explicit label survives adding or removing the link.
- **FR-005**: Operators MUST name the sponsor for sponsored content. A nonblank sponsor name alone triggers [F11 sponsorship disclosure](../004-advertising-privacy-legal/spec.md#entitlements-and-advertising-choices) throughout the announcement. No announcement, sponsored or otherwise, offers a dedicated report action. Dismissing it preserves access to [general support](../012-reports-feature-suggestions/spec.md#access-request-type-and-context) in Profile without passing announcement details or opening the external link.
- **FR-006**: Publishing or scheduling from the draft MUST use only the operator's confirmed content and clear that draft on success. A start today publishes immediately. Replacing the active announcement today requires explicit confirmation after checking future dates. End the previous publication as the new one starts. Cancelling replacement leaves the draft, schedule and publication unchanged.
- **FR-007**: Operators MUST be able to correct a live publication independently of the draft. Corrections preserve its original start, totals and previous displays. To announce a new message, publish from the draft. Each publication starts with zero totals and its own eligibility for automatic display.
- **FR-008**: Operators MUST be able to change the active announcement's end date to today or a later day under FR-018, or withdraw it immediately. Withdrawal, replacement and expiry exclude it from subsequent consultations. Earlier publications never resume and later announcements keep their dates.
- **FR-009**: Operators MUST be able to check the live content, audience and dates or confirm that nothing is active, regardless of the draft or their personal viewing state. Live, scheduled and historical summaries MUST show the first image in the current or final order beside the title and dates when available. Preserve its proportions and show it in full. Adapt to narrow screens and enlarged text. Omit the image area when there are no images. An unreadable image must not block details, actions or results. Validate content, links and dates when publishing, scheduling or changing a scheduled or active announcement. A refusal leaves the last accepted state intact. Apply [F13 feedback and recovery](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) to failed reads, validation and changes.
- **FR-010**: The same announcement MUST be available to everyone with ordinary access, including guests and members with free, paid Pro, gifted Pro or unresolved status. There is no audience configuration, personal targeting, push or [F07 sporting inbox](../011-notifications-delivery/spec.md#restrictions-and-boundaries) entry.
- **FR-011**: On every ordinary check, Blockout MUST show the active publication automatically as soon as it arrives unless this installation has already shown it automatically or FR-012 defers presentation. Check at startup, including [guest continuation](../005-accounts-identity/spec.md#sessions-and-isolation), on later returns under FR-013 and on foreground return from any ordinary screen. Never poll. Show the card over the current screen even after a tap, scroll or change of destination. Record the publication only when its automatic display becomes visible. This record survives account changes and corrections. Loading content, showing the megaphone, previewing and opening voluntarily leave eligibility unchanged.
- **FR-012**: Announcements MUST NOT delay navigation or wait for images. Give the announcement priority over optional prompts at startup. Never show it in the background, over another native presentation, during [F12 access restrictions](../013-administration-app-configuration/spec.md#maintenance-and-access-control), [F14 discovery](../014-v1-v2-transition/spec.md#common-discovery-and-sign-in) or sign-in. Resume on ordinary content in the foreground as soon as those conditions clear, provided the publication is still active.
- **FR-013**: People MUST be able to dismiss immediately, browse the ordered content and voluntarily reopen the active announcement. The megaphone MUST appear only in the Profile tab header for guests and members while an announcement is known to be active, including after viewing. It uses the [F13 rim](../003-shared-quality/spec.md#functional-requirements) without a badge. Its availability MUST be independent of account details and editing or publication permissions. The close control, an outside tap, the system back action and a swipe of the card in any direction MUST dismiss it. Horizontal swipes on gallery images navigate first. Scrolling long content must remain possible without dismissing the card. Keep the shortcut through navigation and background checks until the known end date passes or a check confirms there is no active publication. Short trips may reuse a recent availability check until the publication ends. Recheck on later returns and whenever the reader asks to open the announcement. Reuse loaded public images for the same publication while they remain in memory. A failed background check leaves the screen usable. A failed voluntary request allows retry in place. Preserve the underlying journey. An open announcement keeps its displayed content and link until dismissal. A failed link opening permits retry or dismissal. Each image MUST show a loading indicator in its reserved space until it appears or fails. The message and controls MUST remain usable during loading and after failure.
- **FR-014**: Automatic display MUST start the [F11 advertising interval](../004-advertising-privacy-legal/spec.md#advertising-actions-and-frequency). Voluntary access and link presses leave it unchanged. [F09](../006-pro-subscriptions/spec.md#entitlements-and-states) owns the Pro benefit.
- **FR-015**: Count public automatic displays, voluntary openings and external link clicks separately per publication. Count a display only when the message becomes visible, once per opening. An opening requested by the reader counts as voluntary even on first viewing. Each deliberate link press counts once regardless of destination success. Dismissal, including a press without a link, gallery navigation, administrative checks and previews do not count.
- **FR-016**: Operators MUST see the three aggregate totals for live and ended announcements. Do not track individual viewers, infer unique reach, attribute registrations or provide daily breakdowns. A counting failure stays silent and must not block reading, dismissal or navigation.
- **FR-017**: The private history MUST list each ended publication once, most recent first. Each entry shows the shared title or the first image’s title, first image when available, actual publication period and three totals. Keep all images from the final published version private after it ends. There is no public archive.
- **FR-018**: Operators MUST provide start and end dates in Paris time to publish or schedule. A new publication may start today or later. Its last day may be the same as its first day or later. A future announcement goes live at midnight on its start date. Every publication expires at midnight immediately after its end date unless withdrawn or replaced earlier. Reject overlaps with active or scheduled periods on creation or edit, except for the confirmed immediate replacement in FR-006. Reject any conflict with another scheduled announcement before ending the current publication.
- **FR-019**: Operators MUST be able to review, edit and cancel scheduled announcements before they start. Moving a start date to today follows the immediate publication and replacement rules in FR-006. Managing a scheduled announcement leaves the shared draft intact. A scheduled announcement remains private until its start. Cancellation frees its dates and creates no publication history.
- **FR-020**: Reading and preview MUST show each image in full, in its own frame with the proportions of the first image. Each frame keeps at least the same side margins as the text. When navigating, the frames move with their images across the full width of the card and stay visibly separated. Dim the underlying screen in both reading and preview. Changing the first image sets the proportions for all frames. Readers can use animated arrows to browse multiple images. Place them to the right of the title when space allows and on their own row otherwise. Keep wording left-aligned and respect reduced motion during navigation and dismissal.

### Key Entities

- **Draft**: The shared, potentially incomplete message that operators can resume.
- **Scheduled announcement**: A confirmed message with a future start and an inclusive end date.
- **Publication**: An announcement that went live, with ordered content, one shared button, an optional link and sponsor, and one period of public availability. Corrections belong to the same publication.
- **Publication summary**: The operator's record of the period, identifying label, optional cover and aggregate results.

## Success Criteria

### Measurable Outcomes

- **SC-001**: In Story 1, draft operations, scheduling future messages and rejected changes have zero immediate public effects. Each valid replacement leaves one active announcement matching the confirmed content. The June schedule produces exactly one active message on each booked day and none on June 14. A title alone passes the wording check. A blank required title prevents confirmation even when supporting text is present. Unauthorized users have no access to the draft, schedule, controls, history or results.
- **SC-002**: In Story 2, immediate, delayed and foreground checks yield exactly one visible automatic display per active publication per installation, even after a voluntary opening or account change. Each audience has one shortcut in Profile while a publication is known to be active, including after replacement. The shortcut disappears at the known expiry or when a check confirms there is no active publication. No prompts overlap. Dismissal restores the screen and position reached before presentation. Both wording modes preserve the common button and any sponsor attribution. Gallery navigation and scrolling cause zero unintended dismissals. Every dismissal path records zero clicks.
- **SC-003**: In Story 3, a correction causes zero repeat automatic displays and preserves all three totals. No cancelled or ended announcement is available at the next public consultation. Withdrawing one publication leaves all future dates intact.
- **SC-004**: In Story 4, the controlled sequence yields exactly one automatic display, one voluntary opening and two clicks. The history contains one entry for the publication spanning two months and two distinct entries for the same-day publications, newest first.
- **SC-005**: After automatic display, an eligible free user who continues without restarting the app encounters zero interstitial opportunities on the next nine eligible navigations and the first opportunity on the tenth. A voluntary opening leaves the interval unchanged. On a cold restart, the same announcement does not open automatically and no advertising interval carries over under [F11 FR-006](../004-advertising-privacy-legal/spec.md#advertising-actions-and-frequency). Pro members encounter zero navigation interstitials.

## Assumptions

- [F13](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) governs French content, accessibility and shared interactions. The [design review](../../.specify/memory/constitution.md#iii-design-review) covers voluntary access, reading and preview.

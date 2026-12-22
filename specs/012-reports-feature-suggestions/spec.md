# Feature Specification: Reports and feature suggestions

**Feature Branch**: `docs/profile-access`

**Created**: 2026-09-22

**Status**: Draft

**Input**: F10, [Reports and suggestions](../../README.md#specifications). Guests and members can request help from Profile or identify the screen they are using when something goes wrong. Both paths lead to a private request with a reply address and optional images.

The actors are the person preparing a request and the staff authorized to handle it. Complete sending means that the content and all selected images are transmitted and attached to the same case accessible to authorized staff. Intermediate ticket creation does not constitute complete acceptance.

## Clarifications

### Session 2026-12-21

- Q: What happens to unsaved work when someone confirms a screen report while editing a form? → A: Support opens over the current screen. Leaving support returns the person to their work with all unsaved changes intact.

## User Scenarios & Testing

### User Story 1 — Explain a problem or an improvement (Priority: P1)

As a guest or member, I want to describe a problem or suggest an improvement. If I report the screen in front of me, I want support to know which item I tried to open even when it failed to load.

**Why this priority**: Support must remain usable precisely when another journey does not work.

**Independent Test**: From an inaccessible match, compare a report started by shaking the phone with one started later from Profile. Check the target in each request. With unsaved edits, test dismissing the prompt, completing a report and leaving support without sending. Open help after a failed sign-in.

**Acceptance Scenarios**:

1. **A01** — **Given** a guest or member, **when** they choose “Signaler un problème” in Profile, **then** they can report a problem or suggest an improvement even if account details failed to load. They describe the issue themselves. The form carries no target from a previous screen. (FR-001, FR-002, FR-006)
2. **A02** — **Given** a chosen request type, **when** the person prepares a request, **then** the subject may remain absent; a context-based suggestion remains editable. A logo problem belongs to sporting data. (FR-002, FR-003)
3. **A03** — **Given** a problem or suggestion, **when** the title or description is missing or contains only whitespace, **then** sending is refused with an explanation without losing the other fields. A suggestion uses the same form with guidance adapted to the need and desired improvement. (FR-004, FR-017)
4. **A04** — **Given** a known or absent address, **when** the person prepares to send, **then** they can change the prefilled address; an absent or invalidly formatted address prevents sending, without ownership verification or a deliverability promise. (FR-005)
5. **A05** — **Given** a match that failed to load and a known match identifier, **when** the person shakes the phone and confirms that they want to report the current screen, **then** the form includes the match type and identifier. The name remains absent if unknown. Opening the form sends nothing. (FR-006, FR-032)
6. **A06** — **Given** a failed sign-in, **when** context is attached, **then** the method, stage and safe reason or useful reference may be transmitted. Automatic context excludes passwords, tokens, payment proof, raw errors, raw logs and raw provider content. (FR-006, FR-007)
7. **A07** — **Given** an account or Pro recovery request, **when** the declared address and identifiers are received, **then** they support handling without establishing ownership; decisions remain subject to F05/F09 evidence. (FR-008, FR-028)
8. **A29** — **Given** unsaved edits on a Blockout form, **when** the person shakes the phone, **then** dismissing the prompt leaves the form intact. Confirming opens support over the form without asking to discard those edits. After submitting the report and closing the confirmation, or leaving support without sending, the person resumes the same form with their edits intact. (FR-014, FR-024, FR-032)
9. **A30** — **Given** an ordinary sign-in failure, **when** the person asks for help before signing in, **then** they can open the form. When F12 blocks ordinary access, shaking the phone offers no prompt and a direct link cannot open support. This also applies to an operator using maintenance controls without a personal bypass. (FR-001, FR-006, FR-032)

### User Story 2 — Prepare images and retain input (Priority: P2)

The person can illustrate their request without a mandatory screenshot and without losing their text during preparation difficulties.

**Why this priority**: Optional images enrich a usable text report. Their preparation must preserve input and privacy, and complete selected attachments remain required for successful sending.

**Independent Test**: Compare requests without images, with five admissible images and with a rejected image, then temporary navigation away and back and abandonment.

Automated checks own exact/over-limit text and UTF-16, zero/five/six images, prepared-file bytes and total multipart bounds at their local input boundaries, retaining real-server JSON-part/repeated-file integration. Native qualification uses representative fictional images for actual picker return/cancellation, applicable permissions, format/orientation/proportions, preparation/refusal, passive thumbnails, reachable final actions and a server round trip. Compatible native iOS/Android simulators/emulators are suitable; physical hardware is reserved for a named observation that cannot be reproduced there. Exact 5 MiB files need not be manufactured on each native platform. Shared appearance, enlarged-text and keyboard/content-order checks follow [F13's proportionate qualification](../003-shared-quality/plan.md#proportionate-qualification), without a cross-product of every form state or a dedicated VoiceOver/TalkBack campaign.

**Acceptance Scenarios**:

1. **A08** — **Given** a valid form without images, **when** sending is requested, **then** no screenshot is required. Up to five admissible images can be reviewed and removed before sending. (FR-009, FR-011)
2. **A09** — **Given** five selected images, **when** a sixth is added, **then** the limit is explained and the existing selection and text remain available. (FR-009, FR-012)
3. **A10** — **Given** an image prepared as PNG or JPEG, **when** its size is 5 MiB, **then** it meets the limit; above this, or if the format is rejected, it is not accepted and the text remains available. (FR-010, FR-012)
4. **A11** — **Given** a chosen photo, **when** preparation fails or photo access is denied, **then** an explanation allows the selection to be corrected without mandatory manual conversion or text loss. A selected image in error is not silently omitted when sending. (FR-010–FR-012, FR-018)
5. **A12** — **Given** a populated form, **when** the person temporarily navigates away and back or encounters a failure, **then** input remains available during the journey. Voluntary closing requests confirmation of abandonment; no restoration after restart is promised. (FR-013, FR-014)
6. **A13** — **Given** a request prepared for an account, **when** the account changes, **then** its input is not exposed to the new account and no retry reassigns the request. (FR-015)

### User Story 3 — Send a complete request once (Priority: P1)

The person receives either complete confirmation or ordinary actionable feedback when receipt cannot be confirmed, without a dedicated recovery or partial-delivery journey.

**Why this priority**: The chosen content and images must reach processing together, with ordinary duplicate prevention and manually resolved exceptional duplicates.

**Independent Test**: Walk through failures before and after intermediate creation, a lost response and complete success with a failed secondary alert.

**Acceptance Scenarios**:

1. **A14** — **Given** valid content and admissible images, **when** the content and all images are transmitted and attached to the same authorized case, **then** a single complete confirmation is shown, indicating that any exchanges use the supplied email address. (FR-016, FR-018, FR-024)
2. **A15** — **Given** a submission with an image that cannot be transmitted, **when** failure is confirmed, **then** no completed submission is announced; the form remains available for correction or retry. No option to finish with missing images is offered. (FR-017–FR-019)
3. **A16** — **Given** an intermediate private issue and an attachment failure, **when** processing is corrected or retried, **then** the incomplete issue is not represented as final and files remain authorized/private. Manual cleanup or closure is acceptable, including an exceptional duplicate under FR-021. (FR-018, FR-021, FR-026)
4. **A17** — **Given** a lost response, **when** complete receipt cannot be confirmed, **then** ordinary error feedback preserves the form and permits an explicit new attempt without a receipt lookup. A rare duplicate caused by the incident may be closed manually. (FR-016, FR-020, FR-021)
5. **A18** — **Given** an ordinary double tap or concurrent retry of the same submission, **when** processing succeeds, **then** only one final issue is intentionally created and changed form values do not alter the in-flight submission; after an error, an explicit new attempt may use corrected input. Exceptional failure duplicates follow FR-021. (FR-021, FR-022)
6. **A19** — **Given** a pending or uncertain submission, **when** the form closes or the app restarts, **then** this does not prove cancellation or failure. No automatic draft or result recovery is guaranteed; avoid deliberate resubmission of a known accepted request and handle exceptional duplicates manually. (FR-014, FR-020–FR-023)
7. **A20** — **Given** a completely received request, **when** a secondary alert fails, **then** the request remains accepted; the alert failure is identifiable for operations without requiring a new submission. (FR-025)
8. **A21** — **Given** complete confirmation, **when** the person notices a forgotten image, **then** no journey for editing or adding to the ticket is offered in the application. Any additional exchanges use email. (FR-024, FR-027)
9. **A22** — **Given** no network, **when** the person attempts to send, **then** neither success nor guaranteed deferred sending is announced; input remains available during the journey. If transmission may already have occurred, do not claim cancellation; allow an explicit retry under FR-020–FR-022. (FR-013, FR-020, FR-030)

### User Story 4 — Handle the request within its authorized process (Priority: P1)

Staff have a complete, private case in GitHub, subject to the limits of their role and other domains.

**Why this priority**: Handling must expose no data or grant any right solely on the basis of a declaration.

**Independent Test**: Examine the recipients of the case, files and alerts, as well as requests concerning moderation, accounts and Pro.

Actual provider qualification retains one complete maximum-content/five-image receipt, a later-upload failure and failed/unconfirmed final marking. Compare the original text/context and every attachment reference after REST creation and CLI editing; partial effects never establish complete acceptance. Inspect effective access to the private repository, including inherited organization permissions. Check original image-byte URLs and redirects as the repository owner and signed out, including files from partial attempts. Missing or failed confidentiality evidence blocks real activation; controlled tests and native observations cannot supply it.

**Acceptance Scenarios**:

1. **A23** — **Given** a ticket and its files, **when** a staff member views them, **then** access is restricted to people authorized for this purpose, including for separate files. No personal content appears in a public space or secondary notification. (FR-025, FR-026)
2. **A24** — **Given** a received problem or suggestion, **when** the operator handles it, **then** GitHub remains their tool and history; any replies use email. No guaranteed deadline, promised implementation, in-app messaging or in-app resolution tracking is inferred. (FR-027)
3. **A25** — **Given** a problem concerning a stream link, **when** it is sent to support, **then** no F08 report is counted and no link is hidden by this submission; the moderation journey remains separate. If the match is hidden, neither the case nor its confirmation re-exposes it in the application. (FR-028)
4. **A26** — **Given** a staff member authorized to access the case, **when** they handle a Pro request or sporting correction, **then** this access does not grant F09 or F02 permissions. A request does not automatically correct sporting data or merge accounts. (FR-008, FR-028)
5. **A27** — **Given** a deleted account or an applicable individual request, **when** support data is examined, **then** F11 governs the purpose, retention and handling of personal data in the ticket and files. (FR-029)
6. **A28** — **Given** form, refusal, waiting, ordinary error and confirmation states, **when** they are defined, **then** they apply F13 French language, accessibility, understandable errors and offline limits; an invalid choice route offers a truthful Close/Back exit rather than retrying a nonexistent read. Their visual presentation follows the approved design. (FR-030, FR-031)

### Edge Cases

- When a person cannot shake the phone, they can describe the affected screen in Profile. They may lack the identifier of an item that failed to load.
- An absent subject is not an error; a missing required type, title, description or email address prevents sending.
- Explicitly removing an image before a new attempt after confirmed failure differs from silently omitting it or modifying an accepted ticket.
- Intermediate creation, complete acceptance and sending the operator alert are three distinct facts.
- The absence of a persistent draft does not prove cancellation of an already transmitted operation; exceptional duplicate cases can be resolved manually.
- A support request does not make a hidden sporting resource viewable or open access to other people’s personal data.

## Requirements

### Functional Requirements

#### Access, request type and context

- **FR-001**: The Profile tab MUST offer “Signaler un problème” to guests and members, including during account loading or failure and regardless of Pro status. Selecting this entry MUST open the general support form directly. Profile is the only general support entry in the main tabs. Screens MUST NOT offer a separate control for reporting the current screen. Help MUST also be available before sign-in and after an ordinary sign-in failure. Opening the form MUST NOT require a successful account, contact or context lookup. Every entry, including direct links and gestures, MUST require current ordinary access under [F12](../013-administration-app-configuration/spec.md#maintenance-and-access-control). During maintenance, only an operator with an active personal bypass has ordinary access.
- **FR-002**: The shared form MUST require a type: “Report a problem” or “Suggest an improvement”. Both follow the same contact, privacy, attachment and delivery rules.
- **FR-003**: The subject MUST be optional, suggested only from reliable context and editable: application behavior, sporting data, account and sign-in, Pro subscription, stream links, other. Logos belong to sporting data; absence of classification MUST NOT block sending.
- **FR-004**: Title and description MUST be mandatory and not consist solely of whitespace, with limits of 200 and 10,000 characters respectively. All F10 text limits use UTF-16 code units: a supplementary emoji counts as two. Normalize outer title/reply-address whitespace before checking their constraints. Reject excess with ordinary form feedback and preserve the input. No visible character counter is added; input MUST NOT be silently truncated. Guidance MUST invite a description of the problem or need and desired improvement, without additional mandatory fields for suggestions.
- **FR-005**: Every request MUST include an editable reply email address, prefilled if available. Its format and 254-character maximum MUST be checked without verifying possession or guaranteeing deliverability. Its purpose remains handling and replying, in accordance with F11. Use only already-known contact passively; missing, pending or failed account data does not prevent editing.
- **FR-006**: Each request MUST include the originating screen, application version and useful system and device model information when available, subject to [F11](../004-advertising-privacy-legal/spec.md#support-privacy-and-agreement-with-f10). A general request from Profile MUST NOT infer a subject from browsing history. Only a confirmed screen report may identify a resource automatically. It MUST include the relevant action and the known type and identifier of the sporting resource under F11, even if loading failed. A sign-in failure may include the method, step and safe reason or diagnostic reference. Omit unknown details. An announcement is never a support target. Exclude its type, identifier and viewing history.
- **FR-007**: Automatic context MUST exclude passwords, tokens, payment proof, raw errors, raw logs, raw provider content, search text and filters. Only images chosen by the person may accompany the request, subject to F11 minimization.
- **FR-008**: A declared address, name or identifier MUST NOT prove ownership of an account or purchase. Support applies F05/F09; case access authorizes no linking, merging, deletion or granting of rights through a mere declaration.
- **FR-032**: While F12 permits ordinary access, shaking the phone on any Blockout screen MUST offer to report that screen, including during loading or failure. Dismissing the prompt MUST preserve the screen and input. Only confirmation opens the shared support form over the current screen. Opening support MUST leave the underlying work in progress without saving it or asking the person to abandon it. On leaving support, with or without sending, the person MUST resume the same screen with their input intact while the session and access remain valid. The gesture MUST NOT capture an image or send a request. It MUST NOT interrupt an announcement, an open support form or a pending support confirmation. Blockout provides no setting to disable the gesture. People MUST be able to learn about the gesture and use general support without shaking the phone.

#### Images and input

- **FR-009**: Images MUST be optional and limited to five per request. No screenshot or collection of the rest of the photo library is required.
- **FR-010**: Accepted images MUST be PNG or JPEG and no larger than 5 MiB each after preparation, meaning 5 × 1 024 × 1 024 bytes. Preparing the chosen photos MUST avoid mandatory manual conversion; no tool, dimensions or compression rate is prescribed here. Images exceeding the bounded decoder capacity are refused with ordinary image feedback, without truncating or silently omitting them.
- **FR-011**: The person MUST be able to review and remove chosen images before sending.
- **FR-012**: Exceeded limits, rejected formats, denied permissions or failed preparation MUST be explained without losing text or other valid attachments. A selected but unready attachment MUST be corrected or explicitly removed before sending.
- **FR-013**: Input MUST remain available during the journey after failure or temporary navigation away and back. This rule does not create a persistent draft after restart. The same mounted visit owns text and applicable prepared files under [F13 FR-038](../003-shared-quality/spec.md#functional-requirements); ordinary write, preparation and validation errors keep their form/action feedback.
- **FR-014**: Closing a populated support form voluntarily MUST require confirmation. This decision applies only to the support draft. Abandoning input MUST NOT be equated with cancelling an already transmitted operation.
- **FR-015**: Account changes MUST apply F05 isolation: no exposure of previous input or silent reassignment of the request or its retries to the new account.

#### Complete sending and retries

- **FR-016**: Sending MUST distinguish validation refusal, an operation in progress, ordinary mutation failure and complete acceptance. Failed or lost responses retain editable input with existing failure feedback and permit an explicit manual new attempt, without a dedicated uncertainty mode, verification read or receipt lookup. No intermediate state constitutes success confirmation.
- **FR-017**: Validation refusal MUST identify the relevant input; other failed/lost responses use ordinary mutation failure feedback and preserve the form during the current journey for correction or an explicit manual new attempt. Prevent ordinary duplicate submissions; the exceptional provider-failure limit in FR-021 applies.
- **FR-018**: Acceptance MUST cover the content and all selected images, transmitted and attached to the same case accessible to authorized staff. No selected image may be silently omitted; no incomplete case may be treated as a finalized request.
- **FR-019**: The application MUST NOT offer to finish a submission with selected images that have not been transmitted. After an error, the person may correct their selection before a new attempt; this is not editing an accepted ticket.
- **FR-020**: A lost response MUST NOT be presented as established provider success, refusal or cancellation. Show ordinary error feedback, retain the current input and allow an explicit new attempt. Neither the backend nor mobile performs a confirmation lookup or automatic resend after failure; no recovery after restart is added. A rare duplicate is accepted for manual closure under FR-021.
- **FR-021**: Prevent ordinary double taps and concurrent retries from deliberately creating duplicate submissions. An exceptional provider/network failure may leave a duplicate private GitHub issue; authorized manual closure is acceptable. Incomplete issues and isolated files remain private and MUST NOT be presented or processed as fully accepted. No dedicated reconciliation or crash-recovery system is required to guarantee exactly one external issue.
- **FR-022**: Prevent concurrent sends and freeze the submitted input while an attempt is in flight. After an error, release the form for correction and explicit retry under FR-020. A new attempt MUST NOT mutate previously transmitted content or an accepted ticket. No receipt registry, recovery workflow or indefinite uncertain-form lock is required.
- **FR-023**: Closing or restarting MUST NOT prove cancellation of a transmitted submission. The absence of draft restoration authorizes neither false failure nor deliberate resubmission of a known accepted request; exceptional duplicates remain governed by FR-021.
- **FR-024**: After complete acceptance, an understandable confirmation MUST indicate that any exchanges use the supplied email address. The application MUST NOT offer ticket editing or adding a forgotten image after confirmation.
- **FR-025**: After complete acceptance, attempt a generic signal to a private Discord destination with a link to the private request list. Include no submitted title, email, description, image or other personal content. Alert failure MUST remain identifiable for operations without invalidating the accepted case or requiring another submission.

#### Handling and responsibilities

- **FR-026**: The ticket, contact details and all attachments, even if stored separately, MUST remain accessible only to staff authorized for this purpose. A public space or file URL without access control does not satisfy this requirement; intermediate errors retain these protections.
- **FR-027**: A dedicated private GitHub repository MUST remain the sole durable storage of requests and their native attachments, and the operator handling tool and history. Repository access determines authorized handlers; application administration grants no implicit repository access. Staff close the issue after handling and use email for any replies. Ordinary closure deletes neither the case nor its images. No in-app dialogue, receipt lookup, resolution tracking, automatic email acknowledgement, guaranteed response time or promise to implement a suggestion is added.
- **FR-028**: F10 MUST remain distinct from F08 moderation reporting: a support ticket does not count toward its thresholds or hide any link. Sporting, identity and Pro interventions remain subject to F02/F05/F09 decisions and permissions; the case does not bypass F02/F03 sporting visibility. F12 assigns permissions without implicit general moderator authorization.
- **FR-029**: F11 MUST govern purposes, minimization, retention and requests to delete personal data in the ticket and files. No periodic purge or automatic post-closure deletion is required; this does not authorize unlimited personal-data retention. Blockout organizes no independent backup of support cases or images: recovery depends on GitHub capabilities. These records are not copied into PostgreSQL.
- **FR-030**: The form and its states MUST apply F13: French language, accessibility, understandable errors, safe diagnostics and offline limits. Lack of network means neither success nor a commitment to deferred sending; no new offline action queue is required.
- **FR-031**: The interface MUST cover the guided form, image selection and review, refusals, abandonment, sending in progress, ordinary error and explicit retry, and confirmation as a whole. An invalid choice route MUST retain a truthful Close/Back exit to the form without a fictional read retry. Visual approval remains limited to the [recorded design scope](#applicable-design-evidence) and does not impose or qualify the presentation of a third-party application.

### Key Entities

- **Request**: type, optional subject, title, description, reply email address and reliable context; it does not constitute identity evidence.
- **Image selection**: at most five optional, reviewable attachments, ready or in error before submission.
- **Submission operation**: immutable input for one bounded send attempt; no persistent receipt or mobile recovery record.
- **Accepted case**: content and all images attached, usable only within the authorized process.
- **Secondary alert**: an operational signal, independent of complete receipt and without unauthorized duplication of personal content.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Both guests and members can complete either request type without selecting a subject. In A01 and A05, only the confirmed screen report carries the attempted match identifier. In A29, all original edits survive dismissal of the prompt, completed reporting and cancellation. Across A01–A07 and A29–A30, no prompt captures an image or sends a request, no blocked entry opens support, and every accepted request has a valid title, description and email address. A contact declaration never establishes identity.
- **SC-002**: A08–A13 respect five images and 5 MiB per image, without a mandatory screenshot or text loss after refusal. No account change exposes or reassigns previous input.
- **SC-003**: A14–A19 and A22 produce no false complete confirmation with a missing selected image and no false result after response loss. Ordinary duplicate submissions are prevented; rare incident-related duplicate private issues can be closed manually. Intermediate effects never make an incomplete issue a finalized request.
- **SC-004**: A20–A21 fully distinguish the received request from the secondary alert; no alert failure requires a new submission, and no editing journey after confirmation is required.
- **SC-005**: A23–A27 expose zero personal content to an unauthorized destination and grant no F02/F05/F08/F09 power solely on the basis of the ticket. F11 governs requests to delete personal data.
- **SC-006**: A28 defines accessible states and design needs without presenting writing quality as implementation, provider qualification or approved design.

## Assumptions and limits

- GitHub-native private issues and attachments are the sole support storage. A private Discord signal is independent of acceptance. Complete sending and attachment access require qualification before service launch; they are not inferred from issue creation or a local transaction.
- No response SLA, public voting, suggestion catalog, in-app ticket status or F07 support notification is added. The operator handles requests case by case within their authorized process.
- Input retention concerns the current journey; obligations concerning the effects of a transmitted submission persist independently of the draft. Safe retry does not require exposing a ticket history.
- General quality and abuse-protection limits remain those of F13; no additional product quota, mandatory authentication or new email-verification journey is introduced.
- Design prerequisites follow the [constitution](../../.specify/memory/constitution.md). Existing approvals apply only to their recorded scope; specification acceptance is not runtime qualification.

## Coverage and dependencies

| Domain                                               | Requirements          | Scenarios         | Criteria       |
| ---------------------------------------------------- | --------------------- | ----------------- | -------------- |
| Access, fields, context, declared identity           | FR-001–FR-008, FR-032 | A01–A07, A29–A30  | SC-001         |
| Images, input, abandonment and isolation             | FR-009–FR-015         | A08–A13, A19      | SC-002, SC-003 |
| Complete sending, uncertainty, concurrency and retry | FR-016–FR-023         | A14–A19, A22      | SC-003         |
| Confirmation and independent alert                   | FR-024–FR-025         | A14, A20–A21, A23 | SC-004, SC-005 |
| Private handling and business boundaries             | FR-026–FR-029         | A07, A16, A23–A27 | SC-005         |
| Quality and overall design                           | FR-030–FR-031         | A22, A28          | SC-006         |

| Scope                                                                                                     | Responsibility                                                                                                                          |
| --------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| [F02](../002-sporting-data/spec.md), [F03](../007-sporting-consultation/spec.md)                          | Sporting identity and visibility, target context and authorized interventions; no resource restoration through support.                 |
| [F05](../005-accounts-identity/spec.md), [F09](../006-pro-subscriptions/spec.md)                          | Guest access, isolation, ownership evidence, deletion and entitlement recovery; case access does not confer Pro recovery powers.        |
| [F08](../010-live-contributions-moderation/spec.md), [F07](../011-notifications-delivery/spec.md)         | Link moderation and personal inbox remain separate from support; no moderation threshold or personal support notice is created here.    |
| [F11](../004-advertising-privacy-legal/spec.md)                                                           | FR-028–FR-034, A20–A24: contact, context, privacy, GitHub, complete sending and safe retry; F11 owns purposes, access, and data rights. |
| [F13](../003-shared-quality/spec.md), [F12](../013-administration-app-configuration/spec.md)              | Quality, security and diagnostics; permission assignment according to purpose.                                                          |
| [Corpus consistency](../../.specify/memory/constitution.md), [Design review](../../AGENTS.md#development) | Cross-feature consistency followed by overall design of journeys and states; no visual approval is inferred from this spec.             |

## Applicable design evidence

The [form review](plan.md#design-and-qualification) covers complete submission, confirmation and ordinary errors with retained input and explicit retry. The scope of each design approval is recorded in the plan under the [constitution](../../.specify/memory/constitution.md#iii-design-review).

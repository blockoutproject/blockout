# Implementation Plan: Private support and suggestions

**Spec**: [spec.md](spec.md)

**Input**: [spec.md](spec.md), [F05 identity](../005-accounts-identity/plan.md) and [F11 privacy](../004-advertising-privacy-legal/plan.md).

**Status**: Technical plan for private support. [Tasks](tasks.md) track implementation and qualification; [quickstart](quickstart.md) provides runnable validation scenarios and prerequisites.

## Summary

Offer one private form through Profile, public sign-in help and confirmed screen reports. Restore the covered visit on return while its owner and access remain valid. The existing backend validates the whole multipart submission, creates a private GitHub issue and attaches every selected image through the official CLI. Confirm only a complete case. Otherwise preserve the form and permit explicit retry, accepting rare duplicate issues for manual closure. No mobile receipt lookup or persistent recovery mechanism.

## Technical Context

**Language/Version**: Java 25 / Spring Boot 4.1.1; TypeScript / Expo SDK 58 / React Native 0.88 / React 19.3.0, under [F13](../003-shared-quality/plan.md).

**Primary Dependencies**: Spring MVC/RestClient, Java ProcessBuilder and ordinary image decoding; official GitHub CLI 2.102.0 available through the host-run backend process's explicit `PATH`. Existing React Hook Form/Zod, TanStack Query and SDK-compatible Expo ImagePicker/ImageManipulator. Expo Router owns navigation. Add the SDK-compatible `expo-sensors` package to the mobile workspace for foreground accelerometer events. The CLI is an invoked binary, not a new service or Java SDK.

**Storage**: GitHub private issues and native attachments only. Current mobile draft and private backend temporary files are transient. No SQL ticket table, parallel image store, support backup or migration.

**Testing**: JUnit/Spring MVC with controlled provider/process boundaries; Jest Expo/React Native Testing Library; native image and real private-provider qualification. The actual application and contract verification commands are owned by the repository README.

**Target Platform**: Existing Linux backend, native iOS/Android mobile, GitHub Cloud and a private Discord webhook.

**Project Type**: Mobile application and existing modular backend.

**Performance Goals**: Bounded upload/provider waits, without a latency promise or speculative load/capacity programme.

**Constraints**: Five PNG/JPEG files, each at most 5 MiB after preparation; complete acceptance; confidential storage and diagnostics; no automatic resend, receipt registry, mobile status read, support history or post-confirmation editor. Current global access gates remain effective.

**Scale/Scope**: One intake operation for problems and suggestions, private operator handling and an independent generic signal.

## Constitution Check

The maintainer approved the shared direction and separately approved the final Profile entries, system confirmation, assistance form and receipt on 2026-12-21. The reader shortcut belongs to [F15](../015-in-app-announcements/plan.md#constitution-check). Before research and after interface design, FR-001, FR-006–007, FR-014 and FR-032 retain one visit and the existing multipart boundary. The only new native dependency supplies motion samples. No new storage or service is required. [Native checks](quickstart.md#screen-reporting-on-phones) remain open.

| Principle         | Application                                                                                                                                                                                                                                                              |
| ----------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| I — Specification | F10 owns the synchronous submission and explicit-retry behavior; current requirements integrate these decisions without session narration.                                                                                                                               |
| II — Ownership    | F11 owns privacy and data rights requests, F12 global access and F13 common controls/diagnostics. Their affected support-storage statements are reconciled.                                                                                                              |
| III — Design      | The [approved experience](spec.md#applicable-design-evidence) and its scoped Figma reconciliation were explicitly approved for the affected scope. See [Design and qualification](#design-and-qualification) for the scoped checks.                                      |
| IV — Contracts    | Extend the canonical mobile root with one multipart operation and shared errors. No copied contract, bespoke encoder or generated-output patch. The quickstart guides generation, compilation and consumer validation; those checks do not qualify the private provider. |
| V — Simplicity    | Native GitHub issues/attachments, ordinary labels, one HTTP form submission and manual exceptional cleanup. No durable ticket/work registry, background retry or storage synchronization.                                                                                |
| Prerequisites     | The accepted [F05](../005-accounts-identity/plan.md) and [F11](../004-advertising-privacy-legal/plan.md) plans supply identity/privacy boundaries. Real private-provider configuration and qualification retain their task-specific prerequisites and authorization.     |

## Project Structure

### Documentation

```text
specs/012-reports-feature-suggestions/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/README.md
└── quickstart.md
```

### Source code

```text
apps/backend/   # support validation, GitHub/CLI adapter and independent Discord signal
apps/mobile/app.config.ts  # sensor configuration
apps/mobile/src/app/       # guarded presentation and route composition
apps/mobile/src/features/support/  # gesture, origin, visit and request
contracts/http/mobile/support/
├── paths.yaml
└── schemas.yaml
```

Keep F10 inside the existing applications. Generated DTOs stay at the HTTP boundary. There is no collector integration, new deployable or database schema.

## Complete submission and provider boundary

The [common image decoder](../003-shared-quality/plan.md#mapping-and-conversion-boundaries) owns native content detection and decoding only. F10 keeps whole-input validation, its own pre-raster decoded-buffer budget, distinct unsupported/corrupt refusals and exact private originals. This reuse neither implements nor qualifies the provider-submission stages below.

Bind metadata JSON and repeated image parts with Spring MVC. One cohesive `SupportApiMapper` detaches generated requests and maps complete acceptance. The immutable validated snapshot owns metadata, an opaque request UUID and private temporary paths. Content-detected MIME remains local to validation and generated-extension selection; the known private issue number remains a local orchestration value for same-attempt confirmation. Validate all fields/files before any provider call: required nonblank text, reply-email syntax, optional classification, allowlisted context, file count, actual PNG/JPEG type, size and decoding. The canonical schema bounds title, description, reply email and context strings. The owner-approved UTF-16 counting rule in FR-004 is enforced by Java and the support form's explicit length checks; title/reply-email normalization runs during JSON binding before Bean Validation. Reuse these constraints in ordinary form/server validation, without truncating submitted content. Configure Spring multipart limits to 5 MiB per file and 26 MiB per request, including metadata and multipart overhead; verify the local application boundary against this request. Image decoder checks must not trust filename/MIME or allocate without inspecting image dimensions. Use the accepted 64 MiB decoded-buffer budget: reject inputs whose conservative raster and three-row estimate, `8 × width × (height + 3)` bytes, exceeds that budget before native decoding. This bounds admitted image buffers, not total JVM heap usage. A rejected request creates no provider effects.

Ordinary support sends omit Authorization and do not obtain or renew credentials, so failed or expired sign-in cannot prevent sending. Use the existing Spring resource-server chain with public authorization for this operation: a supplied invalid token still returns 401. When personal maintenance bypass is explicitly requested, use the existing F12 header, credentials and admission checks; an active bypass requires a usable account and current permission. No support-specific security chain or credential validator is needed. Treat optional account/target references as declarations, never ownership evidence or permission to query private account details. Minimum-version and other access gates remain unchanged.

Generate one opaque request UUID for the private case. With images, create an incomplete issue and mark it complete only after all validated attachments are added through the provider integration. Preserve the title, body and successfully attached references. A request without images can be created complete.

Only after every required attachment and the complete marking succeed may the backend return `201`. A failed or lost final marking response propagates as ordinary failure, without a confirmation read. The retained form permits an explicit manual new send; no backend or mobile recovery lookup is added. No old-attempt search, upload replay, transaction spanning external calls or rollback of uploaded files. A timeout or process interruption can leave partial or complete private effects. Manual closure handles incomplete attempts and exceptional duplicates.

Keep attachment files private, use generated filenames and clean them up in all outcomes. Bound provider calls and child-process waits. Keep credentials and raw provider output out of diagnostics.

After complete receipt, attempt a bounded private operator signal with a generic message and no user content. Signal failure leaves the complete receipt intact. Diagnostics record safe outcomes without contact details, submissions, attachments or credentials.

## Mobile and HTTP behavior

### Access and presentation

Compose the motion listener from `features/support` once in `app/_layout.tsx` under access, session and announcement ownership. Use [Expo Sensors](https://docs.expo.dev/versions/v58.0.0/sdk/sensors/) with a French motion purpose string in `apps/mobile/app.config.ts`. Check the merged Android manifest and [block](https://docs.expo.dev/guides/permissions/#android) the module’s unrelated activity-recognition permission. Use normal sampling without high-rate permission, startup authorization prompts or background service. Subscribe only when available, foregrounded and admitted to ordinary content. Remove the subscription and reset [detection](research.md#detect-a-deliberate-shake) on loss of eligibility. Ignore late availability results.

Use the current focused route and its owning feature’s allowlisted facts for the [presentation contract](contracts/README.md#mobile-entry-and-origin). Identify the displayed action, including a failed document opening or a follow attempt, before any successful read. Use the actual host screen for following. Keep the report origin separate from the original account and from form edits. Reuse `support-context.ts` for normalization, `support-device-context.ts` for available platform facts and `SupportJourney` for visit ownership. Replace URL-derived context with a single in-memory handoff consumed at entry.

Use the shared native confirmation once per gesture. Check that the same origin, session and ordinary access still apply on confirmation. Ignore competing gestures during a prompt, support visit, announcement or announcement preview. Respect other active system dialogs and provider-owned UI. Reuse the shared confirmation and image-choice owners to prevent replacing their dialogs. Defer automatic announcement presentation during the prompt and form. Do not blanket-block reports on app-owned sheets or documents.

Place `app/support/_layout.tsx` directly in the root Stack as a [full-screen modal](https://docs.expo.dev/router/advanced/modals/), retaining the public paths, index anchor, choice sheet and visit provider. Guard it with F12 ordinary access. Keep the F14 initial-link gate. During discovery only an in-app confirmed report may cover onboarding, without completing or skipping it. Preserve the existing sign-in flow. Push the support visit over the current route. Pop only that visit when finished. Retain the underlying stack, selection, text and unsaved guards. Only voluntary removal of a populated support draft invokes its discard confirmation. Session and authorization changes follow the existing owners even during a submission.

Present the [F03 reader](../007-sporting-consultation/plan.md#mobile-state-and-navigation) at the same stack level. Keep F12 settings previews in their authorized settings stack as ordinary screens with native Back and the current editor’s in-memory preview. These app-owned surfaces must remain mounted beneath support. A standalone React Native modal can obscure a new route on iOS. Preserve provider and system presentations under their native owners.

### Submission

The [single F13 form composition](../003-shared-quality/plan.md#frontend-form-conventions) applies only to actual consumed reads. After [F15](../015-in-app-announcements/plan.md) dismissal, general assistance remains available on Profile. The reader supplies no context. Move the general entry and announcement shortcut together, removing header flags and both previous shortcut hosts in the same mobile release. Preserve pre-sign-in help and the distinct F08 action. Keep the existing F14 reporting card’s guidance consistent with the gesture and general Profile entry. `SupportJourney` uses [F05 account availability](../005-accounts-identity/plan.md#mobile-session-and-shared-consumers) for passive contact prefill. Opening Support reuses the current account read and preserves its retries. The mounted `SupportVisitProvider` retains RHF text and prepared files across temporary choice routes.

React Hook Form owns the current editable draft; TanStack Query owns the single direct submission mutation, inheriting the existing F13 `createQueryClient` defaults for immediate execution without automatic retry/reconnection replay; Support owns only its immutable send snapshot, credential selection, transport cancellation and current-owner feedback. The form admits zero-to-five ready files; the mutation snapshots the prepared references and metadata before asynchronous I/O. Disable duplicate submission while sending. On ordinary error, retain the form and permit correction/retry. On complete confirmation, offer the existing return action and explain that replies use email. Leaving or restarting proves neither cancellation nor failure; do not restore a receipt or prior submission.

Use the shared image control's existing compact size for Support's empty, prepared and refused image states, following the [approved Support form](#design-and-qualification) and preserving its multiple-image semantics. ImagePicker does not impose square editing; ImageManipulator performs a bounded preparation preserving proportions. A failed or oversized result remains an explicit selection error until replacement/removal, never an omitted file. Native file references are submitted through ordinary FormData rather than base64 JSON. Temporary picker UI retains the form. The first known business UUID binds a provisional draft without clearing it. Losing or replacing a known business UUID, including under the same Auth0 subject, starts a fresh visit. Changing the Auth0 subject also starts a fresh visit. The disposed form and its callbacks cannot change the new visit.

Selected images use the shared passive thumbnails and their field-owned replacement/removal actions, without an enlarged viewer. An invalid choice route keeps the existing card and Close/Back exit to the retained form, with contextual guidance and no fictional read retry.

The [canonical contract](contracts/README.md) owns the exact operation, enum values, fields and responses. The backend supplies one operation to the mobile; GitHub is not exposed as a client API. Existing generated Java/TypeScript clients and validators remain authoritative. No `Location` is invented for a resource with no mobile read route, and no private GitHub URL is returned. The shared unavailable response delegates retry behavior to each operation rather than imposing a read-before-retry on F10.

## Privacy, recovery and shared owners

GitHub is the sole durable support store. Operators need repository access and close issues manually after handling. Any replies use email. Application administrators acquire no GitHub rights. Closing a case does not delete its images; no periodic purge or independent Blockout support backup is organized. PostgreSQL contains none of this content, and GitHub recovery capabilities are the explicit limit.

Requests to delete personal data follow [F11](../004-advertising-privacy-legal/spec.md#rights-and-information). Qualify actual private attachment access before real use.

| Owner   | Reconciliation                                                                                                                                        |
| ------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| F05/F09 | Session isolation and evidence rules remain unchanged; entered email or account reference authorizes no account or entitlement operation.             |
| F08/F07 | Support does not count as a link report and creates no personal inbox notification.                                                                   |
| F11     | Complete acceptance, ordinary explicit retry, private GitHub storage, generic Discord signal and manual rights handling.                              |
| F12     | Global maintenance/unavailable/update gates retain precedence; ordinary sign-in failure does not prevent support.                                     |
| F13     | Shared image control and diagnostics retained; support content remains outside application SQL storage and generic reread-after-interruption wording. |

## Design and qualification

The [approved experience](spec.md#applicable-design-evidence) demonstrates ordinary send/error/retry. Existing fields, image interactions, confirmation and visual direction remain.

The retained Support form and complete-receipt composition supply the approved anatomy. The ordinary Support page keeps its Close action and opening context and uses the shared full-width primary button to submit. Existing field, button and dialog properties express sending, ordinary editable retry and abandonment without separate transient-state frames. Use published library controls and the existing support form pattern, without a reopened-operation screen or persistent uncertain-outcome composition. No provider console, support history or receipt lookup is designed.

[Research](research.md) distinguishes documented official capabilities and inspected supplier code from actual integration evidence. [Qualification scenarios](quickstart.md) cover complete/partial uploads, privacy, lost responses, session isolation, native images and multipart generation. Documentation checks do not establish native sending, permissions or runtime compilation. No constitutional exception is requested.

Apply [F13's proportionate qualification](../003-shared-quality/plan.md#proportionate-qualification) at each actual boundary. `SupportContractTest` exercises handwritten normalization, Unicode-blank refusal, private context allowlisting and zero/five/six-image admission through the support controller. `SupportMultipartIntegrationTest` covers actual local HTTP binding, maximal/over-limit text and supplementary UTF-16, five original files, exact/over-limit 5 MiB files and 26 MiB requests. Retain its generated TypeScript JSON-part/repeated-file integration. Reuse the existing mobile preparation, refusal, count and retained-input tests rather than reproduce their variants in a native matrix.

T049–T051 use representative fictional images on compatible native iOS/Android clients, including simulators/emulators: picker return/cancellation, the permission/refusal path actually applicable to that picker, PNG/JPEG preparation and source conversion, orientation/proportions/legibility, explicit failed-selection correction, passive thumbnails with replacement/removal, reachable final actions and an actual server round trip. A picker that grants access to selected items does not require an artificial general-library permission dialog. Exact 5 MiB native files and a general physical-device matrix are unnecessary; reserve hardware for a named observation that cannot be reproduced on a compatible simulator/emulator. Sample both appearances, narrow layout, enlarged text, ordinary content order and keyboard focus with accessible names/roles/states under F13 FR-030, reusing shared-control evidence without multiplying every state by every condition or adding VoiceOver/TalkBack qualification.

T040 qualifies the [native form states](quickstart.md#explicit-mobile-submission) against the approved compositions and reuses the image observations from T050/T051. T041 owns the [private-provider checks](quickstart.md#private-provider-qualification-matrix) for complete and partial intake, attachment access and the private signal. Real activation requires confirmed confidentiality. T042 combines those results with the business-authorization, diagnostics and F11/F12 checks for A23–A28 and SC-005/SC-006. Reuse each observation while its source, configuration and runtime still apply. T052–T055 retain the wider code, diagnostics, owner-integration and activation review.

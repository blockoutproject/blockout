# Research: Private support and suggestions

## Complete receipt without mobile recovery

**Decision:** One bounded submission, complete confirmation or ordinary form error with explicit retry. GitHub is the only durable case and attachment store. No receipt endpoint, database ticket, outbox, automatic resend or persistent mobile submission pointer.

**Rationale:** The accepted scope permits rare duplicate private issues to be closed manually. A response lost after provider success does not establish failure; an error makes the retained form editable without claiming cancellation. No confirmation lookup follows a failed or lost response, even while the issue number remains known during the current attempt. That reference stays local to send orchestration; the immutable validated snapshot owns metadata, the request UUID and private temporary paths. MIME is needed during content validation and filename selection, with no separate retained value afterward. One `SupportApiMapper` owns both HTTP directions at this boundary, without another bean/lifecycle or provider authority.

**Alternatives considered:** A receipt registry or recovery lookup would add storage, lifecycle and reconciliation solely to eliminate an explicitly accepted exceptional duplicate. A queue would change synchronous complete acceptance. Neither is retained.

## Native GitHub issues and attachments

**Decision:** Use GitHub REST for issue creation and labels and the official CLI for native attachments. Keep issues private. An issue with images remains incomplete until all attachments succeed. The mobile receives an opaque request reference.

**Rationale:** [GitHub documents `--attach`](https://docs.github.com/en/github-cli/github-cli/attaching-files-with-github-cli) for issue creation, editing and comments. The [selected release](https://github.com/cli/cli/releases/tag/v2.102.0) supports this path without copying its internal upload protocol into Java. [REST issue operations](https://docs.github.com/en/rest/issues/issues) and [labels](https://docs.github.com/en/rest/issues/labels) provide the ordinary case workflow. The backend owns its issue body and preserves its content when adding attachment references.

**Limits of evidence:** The [upload implementation](https://github.com/cli/cli/blob/v2.102.0/internal/attachments/attach.go) stops at the first failed upload and cannot undo previous uploads. [Issue editing](https://github.com/cli/cli/blob/v2.102.0/pkg/cmd/issue/edit/edit.go) can persist successful attachment references and still return an error. A nonzero exit does not mean no effects. Only successful completion of all attachments and the final complete marking permits success; a failed or unconfirmed final marking produces ordinary failure without a confirmation read or upload replay.

Restrict the attachment integration to its intended private repository and verify the actual permissions before activation.

**Alternatives considered:** Undocumented direct Java upload calls would duplicate provider internals. Separate object storage would introduce another privacy, retention and association boundary. The official CLI available to the host-run backend adds a binary dependency but avoids both mechanisms; no extra service is needed.

## Confidentiality and issue closure

**Decision:** Operators close issues after handling and use email if a reply is needed. Normal processing has no deletion, periodic purge or independent Blockout backup of support cases or images. Manual privacy requests use the existing F11 procedure.

**Rationale:** [GitHub's attachment documentation](https://docs.github.com/en/get-started/writing-on-github/working-with-advanced-formatting/attaching-files) limits private-repository attachments to people with repository access and accepts PNG/JPEG within a 10 MB provider image bound; the application keeps its stricter 5 MiB bound. Repository permissions, not mobile administrative rights, control handling. PostgreSQL contains no support cases or image bytes.

**Limits of evidence:** Inspect the private repository’s effective permissions, including inherited organization access, to establish who can read the attachments. Follow the original image-byte URLs and redirects as the repository owner and signed out, including successful files from partial attempts. The owner obtains the expected bytes and the signed-out request obtains none. Failed or unavailable confidentiality evidence blocks real activation. Recovery depends on GitHub capabilities. [Repository backup documentation](https://docs.github.com/en/repositories/archiving-a-github-repository/backing-up-a-repository) does not turn a Git mirror into a complete restorable support archive.

## Independent operator signal

**Decision:** Send a generic private Discord message with a link to the request list after complete receipt, using Spring HTTP and `wait=true` on the [official webhook](https://docs.discord.com/developers/resources/webhook#execute-webhook).

**Rationale:** Discord can return the created message rather than merely accepting an unconfirmed handoff. Alert failure never invalidates a complete support case. Exclude all user fields, filenames and attachment content. No raw GitHub webhook forwarding or recovery worker.

## Form, images and multipart boundary

**Decision:** Reuse React Hook Form/Zod, TanStack Query and the shared image control. Use SDK-compatible [Expo ImagePicker](https://docs.expo.dev/versions/v58.0.0/sdk/imagepicker/) and [ImageManipulator](https://docs.expo.dev/versions/v58.0.0/sdk/imagemanipulator/) with no forced crop. One bounded preparation preserves proportions and produces PNG/JPEG; a still-too-large or failed image must be corrected or removed explicitly.

**Rationale:** Support needs no active account/context lookup: passive known-contact cache data is optional and cannot block the form. Existing mounted RHF ownership consumes [F13](../003-shared-quality/plan.md#frontend-form-conventions) without inventing a read card. Ordinary picker/manipulator operations provide the needed preparation without a custom editor or iterative compression loop. The current form owns text and temporary image references; account/session changes discard them and reject old responses. A request without images remains valid.

Use [Spring MVC multipart binding](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-methods/multipart-forms.html) for a JSON `@RequestPart` and repeated image parts, Bean Validation and actual image decoding before provider calls. [Spring Boot multipart properties](https://docs.spring.io/spring-boot/appendix/application-properties/index.html) provide file/request limits and temporary storage. Use 5 MiB per file and 26 MiB per request, leaving space for the bounded metadata and normal multipart overhead; defaults are insufficient. Native cleanup and a `finally` cleanup of CLI temporary files replace a separate storage lifecycle. [ProcessBuilder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ProcessBuilder.html) uses separate arguments, a fixed server repository and environment credentials, never shell interpolation. Native [ImageReader](https://docs.oracle.com/en/java/javase/25/docs/api/java.desktop/javax/imageio/ImageReader.html) can inspect dimensions before decoding; the support boundary uses native decoding with its approved decoded-buffer budget, without a new image service.

[Spring Security authorization](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html) and [resource-server bearer authentication](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/bearer-tokens.html) retain their ordinary roles. The mobile omits credentials and credential renewal for ordinary support sends; the backend permits public access but still rejects an invalid supplied token. Explicit maintenance bypass uses the existing authenticated F12 admission path. A separate public security chain is unnecessary.

The contract bounds titles to 200 UTF-16 code units, descriptions to 10,000, reply addresses to 254 and contextual free-text fields to 256 under FR-004. These are application input limits, not claims about GitHub maxima. They keep ordinary reports usable and leave room for context and attachment references in the provider body. Reject oversize input before provider calls, without truncation, splitting or a visible counter. Qualify the composed issue at these limits, including Unicode and all five attachment references; do not infer provider acceptance from schema validity.

**Alternatives considered:** Square profile-photo cropping changes the meaning of a support screenshot. Silent image omission breaks complete acceptance. Neither is reused merely because another feature uses photos.

**Qualification limits:** OpenAPI multipart array generation, Java/TypeScript compilation, native image preparation, real provider sending and private attachment access are not established by this research. The [quickstart](quickstart.md) describes these checks. No generated-output patch, template fork or custom multipart encoder is selected as a fallback.

The native preparation uses SDK 58's `ImageManipulator.manipulate` load bounds of 2560 × 2560, preserving aspect ratio and baking orientation through the native decoder. This bounds decoding before one save, keeps detailed screenshots as PNG and converts other library formats to JPEG at quality 0.9. It never enlarges small images or retries compression. The prepared `File.size` must be 1–5242880 bytes; an unsuccessful output remains an explicit selected error until replacement/removal. These implementation bounds do not qualify readability or actual native encoding; representative native observations remain in the image qualification tasks.

## Qualification at the owning boundary

**Decision:** Automate exact text/UTF-16, count, file-byte and multipart boundaries locally, retaining actual HTTP JSON-part/repeated-file and generated-consumer integration. Reuse detailed generated MVC and controller/use-case checks; the real-server suite additionally exercises maximal text/UTF-16 and meaningful over-limit refusals. Use representative fictional native images for picker return/cancellation, applicable permissions, format/orientation/proportions, preparation/refusal, preview, final-action reachability and a server round trip under [F13's qualification policy](../003-shared-quality/plan.md#proportionate-qualification).

**Rationale:** Exact byte fabrication on every native platform adds no separate validation guarantee. Compatible native simulators/emulators exercise the functional media path; hardware is reserved for a named observation that cannot be reproduced there. Picker-selected access does not justify inventing a general-library permission prompt. Appearance, narrow layout, enlarged text, ordinary content order, keyboard focus and names/roles/states use representative shared compositions under F13 FR-030, without a state × appearance × font × OS matrix or dedicated VoiceOver/TalkBack campaign.

**Retained actual proof:** The [provider qualification](quickstart.md#private-provider-qualification-matrix) covers a maximum-size submission, attachment privacy and partial failures. A controlled test establishes only its own scope.

**Alternatives considered:** Repeating all exact boundaries and form states on physical devices duplicates deterministic evidence. Replacing the maximum complete/partial provider proof with a smaller upload or mocks leaves composition and permissions unqualified. Neither is retained.

## Input-boundary decisions

Refuse images exceeding the accepted **64 MiB decoded-buffer budget**. The [OpenJDK PNG reader](https://github.com/openjdk/jdk25u/blob/master/src/java.desktop/share/classes/com/sun/imageio/plugins/png/PNGImageReader.java) allocates source-width filter and raster rows. Subsampling alone therefore does not bound those allocations. The support check estimates eight bytes per pixel plus three source rows before decoding; it preserves original bytes and rejects excess. This is a conservative admission budget, not an exact measurement of all native/JVM allocations. The avatar validator's separate pixel limit is not reused.

The operation-scoped Orval `formData` mutator supplies object-valued metadata as an `application/json` Blob and repeated original file parts through native FormData. Expo Fetch owns the wire encoding and boundary. The authored nonblank pattern explicitly includes ECMAScript whitespace so Java and TypeScript agree, including nonbreaking space and BOM. The supported [field annotation extension](https://openapi-generator.tech/docs/generators/spring/#supported-vendor-extensions) connects a small Jackson converter for title/reply-email normalization before generated Bean Validation; the shared Jackson configuration rejects unknown request fields and explicitly disables numeric/boolean-to-string coercion, which its general scalar-coercion switch does not cover.

Support configuration uses Spring Boot. The destination remains unset until authorized. US4 verifies the private destination and attachment access before activation.

F10 uses the accepted native UTF-16 counting rule for text bounds, without changing their numeric values. Java `@Size` and the support form's explicit length checks count a supplementary emoji as two units. This is an explicit additional application restriction beyond JSON Schema `maxLength` code-point semantics, stated in the canonical request description; it avoids replacing generator validation or maintaining templates. Qualify exact/over-limit supplementary-character cases.

## Detect a deliberate shake

Use the [Expo SDK 58 accelerometer](https://docs.expo.dev/versions/v58.0.0/sdk/accelerometer/) on iOS and Android. It supplies acceleration in g and native timestamps in seconds, exposes availability and lets the foreground owner remove its subscription. Reanimated's animation sensor exposes a current vector without the sample timestamp. Delayed JavaScript callbacks could otherwise make separate movements look simultaneous.

Request a 50 ms interval and use sensor time because actual delivery varies. Count three impulses of at least 2 g, separated by 100 to 500 ms, as one shake. Ignore closely spaced samples from a single impact and require a gap over 500 ms to start another burst. Keep only the count and last impulse time during the subscription. These starting thresholds need [phone checks](quickstart.md#screen-reporting-on-phones).

The [Expo Sensors plugin](https://docs.expo.dev/versions/v58.0.0/sdk/sensors/) supplies the French iOS purpose text. The Android package declares activity recognition for its step counter. [Block that permission](https://docs.expo.dev/guides/permissions/#android) and check the merged manifest. The accelerometer needs no high-rate permission at this interval.

Verify recognition on [physical phones](quickstart.md#screen-reporting-on-phones) with the development menu off. Include interrupted motion and [iOS shake to undo](https://developer.apple.com/documentation/uikit/uiapplication/applicationsupportsshaketoedit) with an edited field. Preserve system editing behavior and return a reproducible conflict for review before changing the gesture. A simulated prompt cannot establish recognition.

## Present support over the current visit

The support form and its choices share a visit under `(recovery)`. The Match reader and settings previews use native modals. In an isolated iOS exercise a modal could obscure support. A common stack allowed return to the reader and to an edited sheet in that exercise. Verify [presentation](https://docs.expo.dev/router/advanced/modals/) and return in the app before deciding whether any route needs to move.

Check [protected navigation](https://docs.expo.dev/router/advanced/protected/) during discovery, after account changes and on access loss. The onboarding exception lasts only for the confirmed report. Keep confirmation local to the current visit. External route parameters cannot establish a trusted origin, and the last resource viewed may be unrelated to a general request.

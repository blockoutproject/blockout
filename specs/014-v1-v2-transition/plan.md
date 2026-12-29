# Implementation Plan: V1-to-V2 transition

**Spec**: [spec.md](spec.md)

**Input**: [spec.md](spec.md), [F01 acquisition](../001-source-acquisition/plan.md), [F04 discovery](../008-search-discovery/plan.md), [F07 notifications](../011-notifications-delivery/plan.md) and [F10 support](../012-reports-feature-suggestions/plan.md).

**Status**: Transition and implementation decisions. [Tasks](tasks.md) track implementation and qualification; [quickstart](quickstart.md) separates local checks, isolated hosted preview and native signed-upgrade, provider and mobile-store qualifications. F13 owns server packaging/delivery; infrastructure recovery programmes remain outside this plan.

## Summary

Implement and verify common skippable discovery, explicit first V2 sign-in, ordinary F05/F09 owner composition, protected-logo reassociation and the single read-only legacy status boundary. Preserve existing mobile build/signing identities, production-identity upgrades, native provider qualification, accepted pricing and mobile store-publication/availability conditions. Isolated hosted preview coexists with unchanged V1 under F13 delivery; production activation and cutover retain separate authorization. Local controlled development proceeds independently; infrastructure recovery programmes remain outside this plan.

## Technical Context

**Language/Version**: Java 25 / Spring Boot 4.1.1, TypeScript / Expo SDK 58 / React Native 0.88 / React 19.3.0, from [F13](../003-shared-quality/plan.md).

**Primary Dependencies**: Existing Auth0 native SDK from [F05](../005-accounts-identity/plan.md), RevenueCat/store integration from [F09](../006-pro-subscriptions/plan.md), Expo-compatible AsyncStorage for non-sensitive installation flags, EAS native build/signing and F07 Expo Push configuration. Executable versions are pinned in `apps/mobile/package.json`. Existing PostgreSQL/JPA, F01 acquisition and F04 projection. No new service or migration framework.

**Storage**: V2 PostgreSQL owns the club-logo associations and metadata. Private S3 supplies the accepted images under F13. Preserve indispensable V1 references and usable club-logo files privately before reset. Providers retain identities and purchases. No replicated business database, generic migration table or persistent application cache.

**Testing**: Existing JUnit/Spring MVC/Testcontainers and Jest Expo/React Native Testing Library; actual signed iOS/Android upgrade and provider qualification. Repository verification covers the actual application and contract targets; signed upgrades, providers and release operations retain separate qualification.

**Target Platform**: Existing production app identities on iOS 16.4+ and Android 10 / API 29+ subject to the selected dependencies' native qualification; host-run backend and local native development clients. Older iOS support and a dedicated compensation process are outside scope.

**Project Type**: Existing modular backend, collector and native mobile, with a one-time manually controlled transition.

**Performance Goals**: No added throughput, capacity, availability or maintenance-duration objective. Preserve actual source-cycle, transaction and provider timing constraints.

**Constraints**: No loss of indispensable continuity evidence; no email identity matching; no import notification burst; no old writers after cutover; current privacy obligations before restoration.

**Scale/Scope**: One transition, the current sporting season and three completed seasons, both stores and the actual existing subscriber/identity categories.

## Constitution Check

The approved initial product baseline permits this scoped planning feedback loop. Post-design review confirms the following boundaries. [Design approval](#design-approval) defines the applicable scope.

| Principle         | Application                                                                                                                                                                                                                                                                                                                                                                                                     |
| ----------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| I — Specification | F14 owns transition outcomes. F05 onboarding and session references, F09 pricing, F11 onboarding dependency and F12 admission are reconciled in their current texts.                                                                                                                                                                                                                                            |
| II — Ownership    | Identity, entitlement, sport, push and access remain with F05/F09/F02/F07/F12. F14 coordinates their transition without duplicating their models.                                                                                                                                                                                                                                                               |
| III — Design      | Preserve the approved [common discovery journey](#design-approval).                                                                                                                                                                                                                                                                                                                                             |
| IV — Contracts    | One canonical legacy status root preserves the already distributed wire contract; existing V2 roots remain authoritative for ordinary use. Server generation and actual V1 compatibility remain to qualify.                                                                                                                                                                                                     |
| V — Simplicity    | Native providers, exact protected-logo association and one compatibility read. Controlled permutations complement one real update/store-opening observation per supported installed V1 binary, with exact-build evidence reused only at its observed boundary. No identity migration engine, incremental image synchronization, dual writes or automatic rollback.                                              |
| Prerequisites     | The accepted [F01](../001-source-acquisition/plan.md), [F04](../008-search-discovery/plan.md), [F07](../011-notifications-delivery/plan.md) and [F10](../012-reports-feature-suggestions/plan.md) plans supply the prerequisite boundaries. Local prerequisite boundaries are explicit below; actual continuity constraints remain in the owning specification and are not satisfied by documentary completion. |

## Project Structure

### Documentation

```text
specs/014-v1-v2-transition/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/README.md
└── quickstart.md
```

### Source code

```text
apps/backend/                         # existing owners and legacy status adapter
apps/collector/                       # existing controlled reconstruction
apps/mobile/                          # installation initialization and common discovery
contracts/http/legacy-mobile/openapi.yaml
```

The legacy root describes one boundary of the same backend. It creates no separate legacy deployable, editable contract copy or generated client for V1 binaries that are already distributed. F13's Redocly/OpenAPI Generator chain produces the server interface/DTO; active V2 clients continue to use their existing roots. F13's one-off schema migrations Application is independent of this legacy surface.

## Installation initialization

Before mounting Auth0Provider, read a stable V2-initialized marker from ordinary Expo-compatible AsyncStorage. If absent, call the native Auth0 Credentials Manager's `clearCredentials`, then persist successful initialization. Mount the provider only after both operations succeed. Absence of credentials is a normal case; an interruption before marker persistence safely repeats initialization. Native navigation waits for this local step. A rejected clear/write does not mount the provider; guest navigation and explicit retry remain available under F12. A successful initialization retry replaces that exceptional guest tree and may discard its unsaved local state. The public F12 check is independent and can run in parallel.

The initialization function accepts the application's SDK client and shares an in-flight promise across repeated mount attempts. Trust completion of `clearCredentials()` without a follow-up credential read. The owner accepts silent native deletion failures as an SDK limitation; initialization does not add a Keychain/Keystore check or compensation. Temporary Keychain unavailability and recovery remain observations for T012's native qualification, not a promise stronger than the SDK's result.

This security marker is not the app version and is not reset on each release, sign-out or account recreation. Reinstall follows the installation lifecycle and clears any surviving SDK credentials before personal access. Qualify actual platform backup/restore behavior; the marker contains no profile, credential or entitlement.

The separate optional discovery flag uses ordinary AsyncStorage. Its initial read keeps the ordinary startup wait; rejection presents normal discovery rather than an error/retry screen. The existing `DiscoveryProvider` belongs to the process root above `AccountSessionProvider`, so private subject-tree replacement does not restart discovery. Explicit skip or finish marks that application session complete immediately and starts a best-effort write without a saving state, feedback loop or automatic retry. Sign-in, sign-out and account changes keep this completion until the next application launch even when the flag could not be persisted. Failed persistence may repeat discovery at the next launch. Successful persistence survives ordinary account changes and later releases; interruption before skip/finish remains incomplete, and V1 discovery never substitutes for first V2 discovery. This local owner stays outside HTTP Query and does not share the secure initialization protocol.

The common discovery includes brief former-user information, then uses ordinary guest/sign-in routes. There is no V1-origin detection, separate migration welcome, follow-selection requirement or automatic purchase restoration. Guest completion opens public Search directly. Existing OS permissions and provider choices are not reset as a migration side effect.

## Identity and purchase continuity

Preserve the Auth0 directory and linked identities. F05 establishes a fresh V2 business UUID after explicit authentication. Email and V1 roles confer no V2 identity or permissions. V2 sign-in is independent of the legacy default-role assignment, which remains usable for V1 until retirement.

RevenueCat uses that new business UUID. Read rights already applicable to it through the SDK; historical purchases use explicit restoration with the paying store account. Apply F09's accepted transfer scope and manual assistance for cross-store or unresolved cases. Do not delete RevenueCat customers, relink Auth0 principals or run automatic alias/restore/sync operations merely for migration.

Before destroying an indispensable source, verify that all necessary historical principal/customer/beneficiary references remain discoverable or privately preserved. Cover linked identities, historical identifiers and anonymous aliases actually present, rather than assuming all customer IDs follow one pattern. Retain only references needed for continuity or current erasure obligations, not a full profile export. Verify whether V1 gifts exist at cutover. Provider purchases, identity changes and deletions continue during logo preparation and require a current check before retirement.

## Subscription price and provider configuration

[F09](../006-pro-subscriptions/plan.md) owns the V2 exemption from navigation interstitials and the launch price. Reuse the existing store products, entitlement and shared paywall. Preserve V1 purchase continuity while adapting the shared presentation.

Keep existing prices until the authorized V2 cutover. Apply the launch price to both new and existing subscribers under each store’s renewal rules. Verify applicable localized prices and availability.

Preserve the published app identities, existing store listings, signing and push continuity. Use the [first V2 version mapping](research.md#native-application-and-provider-configuration) and keep build counters above previously submitted builds.

Qualify real signed upgrades, Google and Apple sign-in, purchases and push through their existing owners. Candidate builds and backend deployments are independent.

## Protected logos and sporting reconstruction

Preserve exact FFVB identifiers, original logo references and usable image bytes. Verify completeness and account for any changes made before the source is retired.

Reapply logos only to exact, unambiguous FFVB club matches through F02’s image rules. Verified legacy objects can retain their original reference with read-only access. Replacing or clearing an association leaves the legacy object intact.

Use the existing F01 preparation/reconstruction and F02 acceptance paths for the current season plus three completed seasons, followed by F04's existing projection replacement. Keep source absence, partial recovery and implementation defects distinct. No manual approval per pool, global success percentage or parallel import engine is added. Preserve applicable restrictions before publication. Initial/reconstructed results and links create no F07 personal announcements or push, and V1 follows/inbox/contributions are not imported.

## Cutover and recovery

Use the [signed candidate checks](quickstart.md#signed-candidate-preparation) and keep preview builds distinct from published app identities. Preserve signing continuity and increasing build numbers.

Qualify the isolated preview while V1 availability remains unchanged. The [preview checks](quickstart.md#hosted-preview-and-v1-coexistence) cover candidate behavior with bounded data.

1. Qualify signed upgrades from supported installed V1 builds on iOS and Android, including sign-in, purchases and push.
2. Provide usable store review access through the supported Google and Apple sign-in flows.
3. Verify current F12 grants and a usable owner session before maintenance or deferred opening.
4. Confirm the qualified version is available to download, update and redownload in both stores. This availability precedes any F12 minimum-version increase.
5. Retire V1 and open V2 only after protected records and current obligations are accounted for, legacy reads remain compatible, and old writers can no longer affect V2.

The [legacy contract](contracts/README.md#legacy-mobile-access) preserves the historical representation, read-only thresholds and store links. Temporary V1 maintenance reuses the F12 message and optional image. The retirement response continues to report `maintenance: false` independently of V2 maintenance.

### Qualification boundaries

Follow [F13's proportionate qualification](../003-shared-quality/plan.md#proportionate-qualification). Reuse the existing generated-provider MVC and actual F12 integration tests for flat JSON, required nulls, `no-store`, fixed thresholds/listings and HTTP refusals. Verify that enabled temporary maintenance publishes the stored content while V2 remains available and that the default retirement response keeps `maintenance: false` independently of V2 maintenance. Qualify the temporary route separately from publication and retain the prior route and resource state for recovery. Existing V2 client version-comparison tests cover multi-digit numeric ordering; they do not execute a distributed V1 binary. The [legacy qualification guide](quickstart.md#legacy-status-qualification) separates those controlled checks from the real contract/update/store-opening observation required for each supported installed V1 binary. Confirm that population through current authorized evidence; the two observed builds in [research](research.md#current-v1-evidence) are starting inputs, not an invented exhaustive version matrix. Missing native execution remains in [T043](tasks.md#phase-6-user-story-4--cut-over-without-letting-v1-alter-the-new-state-priority-p1).

State the accepted unavailable-configuration limit directly: without configuration, V1's guards do not guarantee blocking or an update action; after a failed read, retained configuration may still govern display. Do not repeat every network/configuration history on every old runtime. Independently demonstrate that direct authenticated old business calls and delayed writers cannot affect V2, including when the status read fails. T049/T050 retain this actual operational evidence; neither an update capture nor a controlled fixture establishes retirement.

Reuse an observation of an exact candidate across T012/T021/T022/T042 and final acceptance only for its demonstrated outcome, with applicable source/configuration, package, signature, SDK graph and store identity. Recheck changed boundaries; do not repeat unchanged observations merely for a different task. Development clients and preview identities do not qualify signed production binaries. Store submission and actual download/update/redownload evidence remain distinct, as do population reconciliation, launch prices/cohorts for new and existing subscribers, retained identity/purchase references and the actual independent logo association-and-byte copy.

Representative development-client observations cover ordinary discovery and immediate entry; controlled storage inputs cover flag read/write failure, retained session admission and a later launch. Reuse still-applicable native initialization evidence at its demonstrated boundary. These checks do not qualify a signed upgrade, actual Keychain/Keystore failure or platform backup/restore.

Final acceptance remains in [F14's cross-cutting qualification tasks](tasks.md#phase-8-polish--cross-cutting-concerns), including the outstanding implementation and native/mobile review obligations. Reusing evidence does not establish a new qualification. Operational permissions remain separate from documentary consistency.

Reusing older data must respect current erasure, permissions, entitlements, privacy, F07 expiry and actual schema/code compatibility. No infrastructure backup schedule, restoration programme, release orchestrator or functional return to V1 is selected.

## Design approval

The approved common discovery journey includes the final “À toi de jouer” card.

Common discovery uses the [shared Access stage](../003-shared-quality/plan.md#access-composition) for five cards. Keep the header and footer mounted while the current card moves horizontally. Use installed native animation primitives, the current reduced-motion preference and the actual active card geometry. Reuse the existing step state, Previous/system Back, “Passer”, “Suivant” and “Commencer”. Keep inactive or leaving cards outside touch and accessibility traversal. Reset the vertical position when the active step changes and preserve it when only the motion preference changes. Use the third card to explain the [shake gesture and Profile alternative](../012-reports-feature-suggestions/spec.md#access-request-type-and-context). The fourth card explains the prior Blockout experience. Keep the first four pictograms and use a green volleyball in the same circle above the final card’s title. Place “Commencer” inside the final card. Previous and progress stay in the footer. Guest entry reaches public Search through its current path.

The approved scope covers completion, skipping, ordinary Search entry and 320 px with 150% text. Native accessibility, secure storage, signed upgrade and provider continuity require their own qualification.

## Verification and evidence limits

[Research](research.md) separates current source/console observations from provider capabilities and unqualified outcomes. [Data model](data-model.md) identifies retained/reset data without inventing migration tables. [Contracts](contracts/README.md) owns the legacy wire boundary and generation implications. [Quickstart](quickstart.md) specifies local interruption/owner cases and existing native signed-upgrade, provider and store qualification.

Local checks and isolated preview establish no signed V1-to-V2 upgrade, population completeness, price activation, actual protected-source preservation or retirement. The native/mobile cases retain their actual prerequisites and evidence limits. F13 delivery does not authorize public opening or V1 retirement.

## Complexity Tracking

No technical complexity exception is required. The local initialization marker and single legacy read serve specific continuity requirements. A second welcome, alias migration engine, incremental image sync, lasting dual runtime and automatic rollback are unnecessary under the accepted behavior.

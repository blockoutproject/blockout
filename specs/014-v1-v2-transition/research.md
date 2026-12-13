# Research: V1-to-V2 transition

## Current V1 evidence

V1 compatibility depends on the actual published binaries and current provider configuration. Keep the evidence used to qualify native continuity and retained data in the authorized operating records.

Identify supported V1 installations using actual store builds. Historical build records inform selection. Upgrade compatibility requires testing installed binaries.

V2 uses F13’s iOS 16.4 and Android 10 / API 29 floors. Qualify native dependencies, F11 EU27 availability for new downloads and continuity for existing users.

The V1 Auth0 post-login flow depends on application-side default-role assignment for principals without a role. The existing directory and linked identities remain authoritative. Qualify the [V2 audience isolation](quickstart.md#auth0-default-role-isolation), then retire the V1 dependency with the legacy service. Verify actual sign-in on the intended native binary.

Reuse the published native registration. Isolate the V2 sign-in audience so the legacy role assignment remains usable by V1 and optional Auth0 resource-server data leaves V1 behavior intact. Confirm both paths with controlled checks and native sign-in.

Existing store products and entitlements stay in place. [F09 continuity](../006-pro-subscriptions/spec.md) owns the launch price and existing-subscriber behavior.

V1 stores exact FFVB club identifiers and logo references. Verify that retained associations and bytes remain usable and that ongoing collection preserves them. See the [protected logo checks](quickstart.md#protected-logo-rehearsal).

The old gateway declares snake_case JSON fields and the mobile client converts them to camelCase; session guards are false without configuration and maintenance takes priority over the update screen. The [legacy contract](contracts/README.md#legacy-mobile-access) preserves those wire names and requires maintenance false at retirement. Without available configuration, a failed read guarantees neither blocking nor the update action; retained configuration may still govern display. This known limit is not a mandatory network/configuration-history campaign on each old runtime. Stop old business APIs and delayed writers independently, including when the status read fails.

## Common discovery and local credentials

**Decision**: Present common, skippable V2 onboarding on all installations, with short former-user information. Clear local Auth0 credentials once before mounting the provider, then retain normal SDK session restoration. Keep V2 initialization separate from optional discovery completion. A failed discovery-flag read presents normal discovery; explicit skip/finish opens the current session immediately, with ordinary best-effort persistence and possible discovery at the next launch after failure.

**Rationale**: There is no useful need to identify whether an installation came from V1. One stable security marker prevents repeated sign-in on later releases. Discovery is optional: its separate flag prevents unnecessary repeats when persistence succeeds, while session completion needs no successful write. An interrupted discovery is not marked finished. A blocking flag-error/saving/retry workflow supplies no required user outcome. The [Auth0 5.11.3 provider](https://github.com/auth0/react-native-auth0/blob/v5.11.3/src/hooks/Auth0Provider.tsx) attempts credential restoration on mount, so initialization must precede it. The [SDK client](https://github.com/auth0/react-native-auth0/blob/v5.11.3/src/Auth0.ts) exposes Credentials Manager before provider mounting; use its `clearCredentials`, not direct Keychain/Keystore manipulation. Ordinary [Expo-compatible AsyncStorage](https://docs.expo.dev/versions/v58.0.0/sdk/async-storage/) holds only non-sensitive installation flags.

**Alternatives considered**: V1 detection, a second welcome, a marker per app release and browser-wide logout add state or disruption without a continuity benefit. Restoring purchases silently would violate the explicit F09 journey.

**Evidence limits**: SDK source establishes the methods and mounting behavior. Interrupted initialization, credential absence, reinstall and an actual upgrade still require native testing. Controlled discovery-storage failures establish only immediate session entry and possible rediscovery on relaunch; they do not qualify secure storage or session renewal. The normal approved discovery composition remains unchanged when the optional error/saving variants are removed.

## Subscription price and purchase continuity

**Decision**: Reuse the existing store products, RevenueCat entitlement and shared paywall. F09 owns the presentation of the navigation interstitial exemption and the launch price for new and existing subscribers.

**Rationale**: [Apple](https://developer.apple.com/help/app-store-connect/manage-subscriptions/manage-pricing-for-auto-renewable-subscriptions/) applies a subscription decrease to existing subscribers at renewal. [Google Play](https://support.google.com/googleplay/android-developer/answer/12154973?hl=en) distinguishes the base-plan price from legacy subscriber cohorts: changing the base price alone does not move all existing subscribers. Ending the relevant cohorts applies the decrease under native renewal timing, without an application-managed refund or consent flow. [RevenueCat pricing guidance](https://www.revenuecat.com/docs/subscription-guidance/price-changes) leaves price changes to the stores. Keep localized native prices authoritative, including currency/tax effects.

**Alternatives considered**: New products create unnecessary subscription migration. An automatic Auth0-to-RevenueCat alias engine adds identity ownership and recovery; F09's native restoration and verified manual handling meet the accepted need. A price hardcoded in the mobile can disagree with the actual offer.

**Evidence limits**: Store review, propagation and renewal dates do not form an atomic release. Qualify both stores and the actual historical association categories before destroying indispensable evidence. A successful sample does not prove population completeness. Verify whether V1 gifts exist and preserve any applicable benefits under F09.

## Native application and provider configuration

**Decision**: Retain the published app identities, EAS project, valid signing and push, and increasing build counters. The first V2 candidates use `2.0.0` as their published version. TestFlight and Play testing carry beta status. Store publication can promote the accepted build at the same version.

**Rationale**: Expo supports [remote version management](https://docs.expo.dev/build-reference/app-versions/). [TestFlight](https://developer.apple.com/testflight/) supports testing builds before publication. [Android versions](https://developer.android.com/studio/publish/versioning) distinguish the user-facing name from the increasing build code.

Use the [repository development setup](../../README.md#local-development) for local work. Preview and published builds use separate identities to keep development and upgrade evidence distinct.

[Expo internal distribution](https://docs.expo.dev/build/internal-distribution/) supports preview on compatible test devices. [F13 hosted delivery](../003-shared-quality/plan.md#hosted-packaging-and-delivery) describes isolated preview with bounded data.

**Alternatives considered**: Recreating apps/projects would break update or provider continuity without a need. Retaining unsupported devices through a second runtime or compensation programme is outside the accepted scope; iOS 16.4 remains the V2 minimum.

**Evidence limits**: Signed upgrades, provider callbacks and push tests establish credential usability.

## Preservation with a manual freeze

**Decision**: Preserve exact FFVB identifiers, logo references and usable bytes, then reapply only certain matches through F02. Existing verified objects can remain as read-only legacy references.

**Rationale**: Protecting changes during capture keeps the verified copy usable. Read-only legacy references support reuse, and the independent copy protects against loss of the source object.

**Alternatives considered**: Change-data capture, mirrored image stores and repeated full exports add operations without a current need. Name-based matching risks incorrect ownership. Unknown associations remain privately retained; they do not justify invented clubs.

**Evidence limits**: Purchases, new principals, revocations and privacy obligations are not frozen by this administrative pause. Check their current provider state and retain only indispensable private references before destruction. No complete user-profile export, erasure ledger or universal retention period is added.

## Controlled release and retirement

**Decision**: Prepare and qualify V2 while V1 still serves users, publish manually after review, and retire ordinary V1 only once both stores actually distribute the compatible update. Serve its single legacy status read from the V2 backend; stop old writers, jobs and direct business access before public V2 opening. Recover through V2 repair/restoration afterward.

**Rationale**: [Apple review guidelines](https://developer.apple.com/app-store/review/guidelines/) require usable review access and backend services. Use the supported Google/Apple sign-in methods for review. Verify the reviewer instructions, account access and required operating grants before maintenance. A store update screen alone cannot stop an already authenticated old client or worker.

**Alternatives considered**: A lasting V1 facade, dual writes, a generic migration coordinator and a promised rollback to incompatible V1 data add substantial complexity. One frozen public read is sufficient for the installed client; it is not a second backend deployment.

**Evidence limits**: Actual availability, qualified continuity, current protected copies and effective writer retirement are future release gates. [Apple availability rules](https://developer.apple.com/help/app-store-connect/manage-your-apps-availability/manage-availability-for-your-app-on-the-app-store/) and [Play country distribution](https://support.google.com/googleplay/android-developer/answer/7550024?hl=en) require checking existing-user update/redownload and offer access when moving new downloads to EU27. No automatic store monitor, arbitrary maintenance duration or guaranteed rollback is inferred.

## Proportionate legacy and exact-build qualification

**Decision**: Keep one meaningful real compatible-response, update-action and store-opening observation per supported installed V1 binary. Reuse existing controlled server/client-boundary tests for serialization, numeric-version and HTTP-refusal permutations. Reuse exact-build observations only at their demonstrated boundary under [F13](../003-shared-quality/spec.md#evidence-scope) and the [qualification plan](plan.md#qualification-boundaries).

**Rationale**: The historical JSON and fixed retirement configuration are server-owned and already testable independently of mutable F12 settings. Repeating those permutations on every old runtime adds no new server evidence. The retained real observation verifies the distributed client's actual consumption and destination opening. The known no-configuration limit can be stated directly; actual cessation of old calls and writers remains a separate proof even on status failure.

**Alternatives considered**: An exhaustive device/history matrix repeats deterministic checks. Replacing every real observation with fixtures would leave binary compatibility, native SDK integration and store behavior unproved. Neither is required by the bounded qualification scope.

**Evidence limits**: Existing comparison tests exercise V2 client logic, not V1's distributed algorithm. Observed versions alone do not establish the supported population. Package, signature, SDK graph, store identity and relevant configuration/source must still match for reuse. A development client cannot replace signed production or download evidence. Population, both-store purchases, new/existing-subscriber pricing and cohorts, indispensable private references and logo bytes/associations retain their actual obligations and owners.

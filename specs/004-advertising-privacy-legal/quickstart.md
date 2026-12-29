# Quickstart: validate advertising, privacy and legal documents

Use the [local development setup](../../README.md#local-development) and fictional accounts, reports and images. Run the focused mobile and legal-document checks:

```sh
npm run test --workspace=@blockout/mobile -- --runInBand src/features/advertising src/features/privacy
./mvnw -B -ntp -pl apps/backend test -Dtest=LegalDocumentContentTest,LegalDocumentsWebMvcTest
```

## Interstitial lifecycle

Check eligible sporting navigation, missed ad opportunities and dismissal. Verify that navigation advances exactly once and that backgrounding, route changes or lost eligibility never produce a late or duplicate ad. Repeat with and without a visible automatic announcement using the [F15 frequency scenarios](../015-in-app-announcements/quickstart.md#reader-and-results). See the [frequency and eligibility rules](spec.md#functional-requirements).

## Native privacy choices

Cover first and returning visits, prior choices, refusal and provider failure. Ordinary entry remains usable. Check that the Profile privacy action follows the native provider's effective choices, including for Pro.

## Native configuration

Use the [supported local native clients](../../README.md#application-processes). On iOS and Android, open and return from the legal documents through the native browser. Check direct access to the privacy and deletion information. Device consent, mediation and store behavior require their own authorized qualification.

## Scenarios and expected outcomes

- Compare guests, confirmed free accounts, Pro and unresolved rights against the eligibility rules. Keep blocked access and unresolved rights free of ad requests.
- Read each legal document without an account. Check that an opening failure leaves the originating action usable and that the browser owns reading and return.
- Select representative native paths for accessibility under [F13](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).

### Support privacy cases

Use [F10’s support scenarios](../012-reports-feature-suggestions/quickstart.md#essential-scenarios) with fictional contact details and images. Compare general help and a [confirmed report on a failed Match](../012-reports-feature-suggestions/quickstart.md#screen-reporting-on-phones) for SC-007. Verify retained edits and useful current context after failure. Automatic context and technical diagnostics exclude private payloads, and only complete receipt counts as submission. Follow the [F15 native and release checks](../015-in-app-announcements/quickstart.md#native-and-release-checks) for general support after dismissal and the store review before sponsored use.

### Manual rights cases

Check that a current contact restriction survives editing, recollection and recovery from older data. Use the [privacy requirements](spec.md#functional-requirements) for rights, authorized handling and diagnostic limits.

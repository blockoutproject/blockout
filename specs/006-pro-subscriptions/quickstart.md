# Quickstart: validate Pro

Use the [local development setup](../../README.md#local-development) and controlled entitlement inputs. Start with the focused mobile suite:

```sh
npm run test --workspace=@blockout/mobile -- --runInBand src/features/pro
```

## Scenarios and expected outcomes

Compare free, paid, gifted and unresolved rights. Verify that current confirmed rights determine Pro presentation and advertising eligibility. Hold a result across account departure and confirm it cannot apply to the next account.

### Configuration review and representative native formats

Check the current paywall and authorized test purchases on compatible native clients. Treat the provider configuration and actual purchase and restoration as separate observations.

### Native purchase and management qualification

Open Pro through its standard in-app entry. Confirm that opening, purchase and management use the configured provider actions and keep failure and dismissal understandable.

### Restoration and assisted recovery

Exercise explicit restoration with authorized fixtures. Verify the current account's outcome and the supported assistance path when normal restoration leaves rights unresolved.

### Owner-console gifts

Use controlled gift states to verify activation, expiry and revocation without changing billing. Authorized provider qualification verifies the actual transition for the intended recipient.

### Current-account appearance comparison

- On iOS and Android compare the [Profile](../005-accounts-identity/quickstart.md#profile-overview-and-editor-qualification) row with the eligible banner in both themes. Check a leading trophy icon on the Profile row, one shared signature, one accessible action per entry and only the known status under the email. Switch accounts and appearance. Verify unchanged navigation and sporting colors.
- Exercise the [FR-017 loop](spec.md#purchase-and-subscription-consultation) for guest and free access. Check the static benefit without a price and with Reduce Motion. At narrow width and enlarged text, the last action stays reachable and the bar stays still as captions change.
- Dismiss guest sign-in and the connected paywall back to the source. Check originating-screen feedback on opening failure. Record provider actions separately.

## Evidence and release boundary

Record which local, native and provider cases were observed. Controlled inputs establish application behavior. Actual purchases, restoration and store availability need distinct authorized evidence. See [F09 requirements](spec.md#functional-requirements).

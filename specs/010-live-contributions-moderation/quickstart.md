# Quickstart: validate contributions and moderation

Use the [local development setup](../../README.md#local-development), fictional accounts and stream addresses, and controlled notification inputs. For Match entry, run the focused mobile checks. Use the backend cases for changes to authorization or publication.

```sh
./mvnw -B -ntp -pl apps/backend verify \
  -Dtest=StreamAddressTest,ContributionEligibilityTest,ContributionSubmissionWebMvcTest \
  -Dit.test=SubmitContributionIntegrationTest,ContributionAnnouncementsIntegrationTest,OwnContributionLifecycleIntegrationTest
npm run test --workspace=@blockout/mobile -- --runInBand src/features/contributions
```

## Contracts and access

Start with the [contribution contract](contracts/README.md). Check current account, match visibility, publication rights and exact version ownership. Public responses expose the active contributed link without revealing private history or attribution.

## Versions, quotas and concurrency

Exercise submissions, replacements and competing decisions using the real local persistence tests. Verify current revision, quota and restrictions, and confirm that required announcement failure rolls back publication.

## Reads and mobile

- On [Match](../007-sporting-consultation/quickstart.md#match-recap-and-missing-facts), verify direct proposal when permitted, “Modifier le lien” alone for the exact owner and viewing for a different account. Only an eligible report targets that displayed version. Guest invitations never replay an action. Professional media grants no contribution rights.
- Compare the match identity in the proposal, history, report, queue and moderation detail, including loading and missing artwork. Check that a long link stays readable before and after editing. Verify that only authorized detail offers a public Match destination.
- Delay then fail mandatory ownership. Verify Match Retry without a premature Open action. Fail optional eligibility separately and keep public facts available. Retain input after a lost acknowledgement. A read retry cannot replay a write.

### Representative native cases — T049

Distribute submission, withdrawal, reporting and moderation across representative native clients. Cover useful failure feedback, ordinary keyboard and navigation, and current-session changes.

### Personal contribution lifecycle

Check independent active and pending versions, read-only history and withdrawal of the exact current version. A retry of an old withdrawal never affects its replacement.

### Private moderation

Check current authorization and versioned decisions, pagination, return to the current editor and the exact-version report flow. Report history retains its accepted anonymity and an erased account cannot regain attribution.

## Original-account attribution erasure

Use local erasure integration tests to verify that removing an account preserves ownerless history and applies current restrictions. A different signed-in account must never receive the erased owner's private history or work.

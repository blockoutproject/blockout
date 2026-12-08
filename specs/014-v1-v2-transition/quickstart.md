# Quickstart: Verify transition behavior

Follow the [local setup](../../README.md#local-development), [repository checks](../../README.md#verification) and [transition specification](spec.md). Use disposable services and fictional identities, file references and purchase cases.

## Scenarios and expected outcomes

Check common discovery on an ordinary start, an interrupted start and after retry. Exercise an existing linked identity, an unlinked identity and an explicit purchase restore. Compare legacy status and new-client access, including an unavailable configuration.

## Hosted preview and V1 coexistence

Actual preview checks require an authorized isolated environment and a compatible build. Reuse working local scenarios to check sign-in, Profile, sporting data, search and inbox. Maintainers verify that the exercise preserves V1 availability.

## Signed candidate preparation

Maintainers qualify the exact signed binaries. A local development client verifies application behavior. Native upgrade, provider continuity and store availability each require observation at their own boundary.

## Identity and Pro owner integration

Use the existing transition tests with fictional accounts. Verify that linked methods resolve to the retained identity, the new profile starts with new personal state and purchase restore is explicit.

## Auth0 default-role isolation

Use the account owner tests to verify that the new client receives the intended identity behavior without inheriting legacy roles. Actual sign-in and renewal remain part of authorized provider qualification.

## Protected-logo rehearsal

Use fictional identifiers and files. Verify exact matching, including significant leading zeros, and refusal of missing, ambiguous or unusable input. Replacing a protected association must preserve the original file.

## Local reconstruction and silent initial mode

Use disposable PostgreSQL and OpenSearch. Run the existing reconstruction tests and verify stable sporting identities, rebuilt search and silent initial imports. An eligible ordinary event after reconstruction can still produce its usual notification.

## Legacy status qualification

Use the existing contract and admission tests for malformed or unavailable configuration, version ordering and the old-client response. Maintainers separately observe the supported installed binaries and verify effective retirement before opening V2.

### Repository F12 integration

Verify that legacy status and current application access follow the respective settings without granting new access on a failed read.

## Common discovery

On a compatible native client, check completion, skip, Back, enlarged text and reduced motion. Verify that a failed optional completion write does not block entry.

## Actual discovery owners and fresh personal state

Check secure initialization before sign-in and use the integrated owner tests to verify fresh Profile, follows and inbox after the transition. Old session callbacks must not attach to the new account.

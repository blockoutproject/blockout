# Quickstart: validate search and discovery

## Prerequisites

Follow the [repository verification commands](../../README.md#verification). Use synthetic sporting fixtures and the [search specification](spec.md) for expected behavior.

## Contracts and access

Verify the [canonical contracts](contracts/README.md) through the generated consumers. Check public reads, access restrictions, invalid cursors and a retryable engine failure separately from a successful no-match result.

### Local search infrastructure

The optional Compose profile runs OpenSearch locally. Use local Docker, OpenSSL and the [backend environment example](../../apps/backend/.env.example).

```sh
bash infra/opensearch/prepare-local.sh
docker compose --profile search up -d --wait opensearch
```

Load `local/opensearch/backend.env` into the backend's [local application environment](../../README.md#application-processes). The setup script accepts `--renew-tls` for an existing local setup. For an isolated search check, run `npx nx run backend:test` with Docker available.

## Matching, choices and complete browsing

Use fixtures with reordered terms, ambiguous names and multiple pages. Check useful matches, stable continuation and consistent browsing after selection.

### Current options and retained filters

Change the searchable fixtures after a selection. Verify current options and preserve valid filters across a failed refresh.

## Projection and privacy

Restrict a previously indexed resource and verify that current access rules win, including during rebuild. Use the repository's `SearchRestorationIntegrationTest` to exercise local rebuilding from PostgreSQL.

## Mobile journey

On a compatible development client, open Search, type a query, change a filter, open a result and return to the same context.

### Result cards and traversal

Exercise multiple result types and a continuation failure. Keep the loaded results and retry only the failed read.

### Result activation

Verify exact identity and destination on activation. An unavailable item follows the existing recovery path.

### Read-failure recovery

Check explicit Retry after an isolated engine failure and successful empty results separately.

### Current session, restriction and support integration

Change session during a pending read. Stale results grant no access. While ordinary access remains valid, general support is available in Profile. A blocking F12 gate removes the visit and prevents every support entry.

### Current examples

Use synthetic examples for ambiguous names, diacritics and independent sporting categories.

## Evidence limits

Local fixtures qualify the tested behavior. Follow the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) for changed native views.

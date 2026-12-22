# Quickstart: validate sporting integration

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic sporting data and controlled HTTP peers. Run `npx nx run backend:test` for the backend checks.

## Identities and useful partial success

Replay a complete calendar, then submit a postponement and a partial read. Verify stable identities, retained facts and absence reconciliation only for complete qualified scopes.

Reverse both known teams on the same FFVB reference. Check the returned team order, unchanged match ID, retained score and points by team, and a single announcement across repeated reads. Try a real correction and a withdrawal. A substitution or LNV reversal must still fail locally and prevent absence reconciliation.

## Ordering and transactions

Use controlled observation timestamps and ordinals. Check that a stale write cannot replace newer facts and that an independent valid item can still commit.

### Calendar SQL profile

Use disposable PostgreSQL fixtures to check calendar queries and transaction behavior. Keep the test data small and representative.

### Collector-to-sporting boundary

This opt-in suite runs a packaged backend and synthetic HTTP peers. It resets its fixtures, so use a fresh disposable database. Follow the [local database setup](../../README.md#local-postgresql) in a separate Compose project with `POSTGRES_PORT=5484` and use port 5484 for the migration too.

In the shell that runs the test, export `BLOCKOUT_IMAGES_BUCKET` and `AWS_REGION` from the [backend example](../../apps/backend/.env.example) so the packaged backend can start without AWS credentials. Logo uploads in `CollectorPresentationBoundaryIntegrationTest` also require a disposable local S3 service with a test bucket, a local endpoint and synthetic credentials.

From the repository root, bundle contracts and package the backend with `npx nx run backend:build`. Then run the focused integration test, using the URL and test-only credentials of that disposable database.

```sh
./mvnw -B -ntp -pl apps/collector verify \
  -Dit.test=CollectorSportingBoundaryIntegrationTest \
  -Dblockout.qualify-collector-sporting=true \
  -Dqualification.backend-jar="$PWD/apps/backend/target/backend-0.0.0-SNAPSHOT.jar" \
  -Dqualification.backend-port=8184 \
  -Dqualification.database-url=jdbc:postgresql://127.0.0.1:5484/blockout \
  -Dqualification.database-user=blockout_app \
  -Dqualification.database-password=local-app-only \
  -Dqualification.migration-user=blockout_migration \
  -Dqualification.migration-password=local-migration-only
```

For the public match read after an FFVB reversal, run the same command with `-Dit.test=CollectorSportingReadIntegrationTest`. A second synthetic observation supplies points in the new order and omits the overall score. Verify the retained winner and the independent observation times.

### Result announcement transaction

Run the backend result-announcement integration tests. Compare an eligible first final result, a replay and an interrupted write. Verify that the result and announcement follow their owning transaction rules.

## Contracts and fields

Use the [canonical contracts](contracts/README.md). Check that read responses distinguish observed values, unavailable facts and recognized special results.

### Generated facts and public reads

Generate the consumers and read synthetic calendar, standings and Match fixtures through the backend. Verify identity, current visibility and source-independent public responses.

## Classification and division editors

Exercise a permitted classification and a refused edit. Confirm stable sporting references after a valid division change.

## Presentation, contacts and continuity

Check an approved presentation update with fictional contact details and synthetic images. Compare the public projection before and after a restriction.

### Collector logo and locality acceptance

Compare newer and stale synthetic observations. Confirm that accepted logo and locality facts follow the [sporting requirements](spec.md#requirements).

### Current visibility and projection boundary

After a restriction, compare an exact read with a retained search projection. Current visibility wins for both.

### Current restrictions and presentation

Verify that replacing a projection or replaying a provider observation preserves the restrictions currently in force.

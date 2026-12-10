# Quickstart: validate the F13 foundation

Use the [repository setup](../../README.md#local-development) and the [F13 specification](spec.md). Choose checks for the boundary you changed and use synthetic fixtures.

## Prerequisites and commands

Run the [standard verification](../../README.md#verification) from the repository root.

```sh
npm run verify
```

## Contract boundary

Check the [OpenAPI contracts and their consumers](contracts/README.md) together. Exercise valid, malformed and additive messages through the actual adapters. When generator configuration changes, check clean regeneration and compile the affected consumers.

## Mapping and conversion

### Java coverage

Check omitted and explicit-null values, time and numeric conversion, and retention of identities and managed state in the owning tests.

### Mobile coverage

Check request intent, generated response validation before caching, and the difference between unknown, empty and refused data.

### Verification and review

Use the existing test for the changed boundary and record any checks that require a native or provider environment.

## Application transactions

Use PostgreSQL integration tests to verify authorization, rollback and retained state. Exercise partial success and uncertain outcomes through the [owning feature plans](../../README.md#specifications).

### Shared backend reads, images and authority

Check current visibility and permissions through the real HTTP and persistence paths. Use synthetic images and verify that a failed replacement preserves the accepted image.

## Mobile identity, reads and commands

### Authorization and private resources

Switch between accounts, guest state and blocked access. Check that private reads, cached resources and late callbacks stay with their owning identity.

### Commands and forms

Exercise omitted values, explicit clears, failed submissions and draft retention. Verify that recovery rereads current state without replaying a write.

## Native UI and approved design

Compare the changed flow with the [approved design scope](spec.md#evidence-scope) using a compatible native build.

### Controls, appearance and accessibility

Check light and dark appearance, enlarged text, reachable controls and the accessibility settings relevant to the change.

### Feedback and read recovery

Exercise loading, missing content, partial failure and Retry on the owning screen. Retain authorized content and let the next successful read replace it.

### Paging, chrome and navigation

Check native scrolling, pagination, return context and tab or header behavior in the screens affected by the change.

### Profile, forms and contextual sheets

Check keyboard behavior, draft retention and dismissal in a representative field or sheet.

### Single-image fields

Use synthetic PNG and JPEG files. Exercise selection, crop, cancellation and retention of the accepted draft after an invalid choice.

### Native qualification limits

Record the build, platform, accessibility setting and observed result for each applicable check.

## Native build candidates

Use the native variant that exercises the changed behavior. Maintainers record exact signed candidates and hosted checks privately.

## Data and schema

Use disposable PostgreSQL and the existing [schema and startup verification](plan.md#runtime-data-and-consistency). Check schema validation under the application role and run migrations with the migration role.

### Restore into the new baseline

Qualify the current Liquibase baseline on an empty test database. Check schema compatibility, data and sequence preservation, and recovery from a failed migration.

### Local image testing

Use the existing S3 test double and synthetic files to verify upload, authorized read, replacement and removal.

### Hosted preproduction

Maintainers record the deployed revision, readiness and any evidence that requires an authorized environment in the private operations guide.

### Preproduction application images

Qualify the owning image flow in an authorized environment with test fixtures. Check access and retention before and after the change.

## Application diagnostics and health

Verify aggregate readiness and that technical diagnostics exclude credentials, payloads and private identifiers. Use local fixtures for error and failure cases.

### PostgreSQL statement timeout

Run the calendar integration and native readiness tests against disposable PostgreSQL.

```sh
npm run bundle:contracts
./mvnw -B -ntp -pl apps/backend -Dtest=ReadMatchCalendarIntegrationTest,HealthIntegrationTest test
```

In an isolated preproduction copy with synthetic data, hold an `ACCESS EXCLUSIVE` lock on `sporting_pool` in a separate transaction and request `GET /matches` for a visible pool. Compare the baseline failure with the candidate's existing unavailable response (503) and `QueryTimeoutException` log. Check that the candidate has no matching Hikari eviction. The local integration test verifies PostgreSQL cancellation (`57014`) directly. Release the lock with `ROLLBACK` and verify the same request succeeds. Exercise `/health` separately to confirm the unresponsive-database bound.

Compare the same public and signed-in calendar requests at the same pace under ordinary activity, then during collection, a backup, and both together. Use comparable baseline and candidate windows. Record response times by route for successful requests, both 500 and 503 counts, pool connection failures and PostgreSQL wait categories during any spike. Check collection admission, calendar ingestion and completed results for new cancellations or missing accepted work. Judge the candidate by successful work and connection failures as well as by HTTP status. Keep deployment diagnostics in the private operations record.

### Mobile error filtering

Use the existing mobile observability tests with synthetic events to verify local filtering and default reporting settings.

## Retained data and club-logo continuity

### Current restrictions and compatible data

Restore synthetic state to a disposable database. Verify that current account, rights and visibility rules govern subsequent reads and writes.

### Protected-logo handoff

Exercise exact identity matching and read-only legacy associations with test fixtures. The [transition specification](../014-v1-v2-transition/spec.md) owns real retention and cutover decisions.

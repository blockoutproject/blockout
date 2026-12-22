# Blockout

**[App Store](https://apps.apple.com/fr/app/blockout/id6752107208) · [Get it on Google Play](https://play.google.com/store/apps/details?id=com.blockoutproject.blockout)**

Follow French volleyball on iPhone and Android, from amateur leagues to professional competitions. Keep up with your favorite teams and find match schedules, scores, standings and club information in one place.

[Report a bug](https://github.com/blockoutproject/blockout/issues/new?template=bug.yml) · [Suggest a feature](https://github.com/blockoutproject/blockout/issues/new?template=feature.yml) · [Find a first task](https://github.com/blockoutproject/blockout/contribute) · [Start contributing](CONTRIBUTING.md)

## Get help

For private help with your account or the app, open **Profil → Aide → Signaler un problème** in Blockout. Before signing in, select **Besoin d’aide ?** on the sign-in screen. [Report security vulnerabilities privately](SECURITY.md).

## Source code

This repository contains the mobile app, its HTTP backend and its data collector.

The source is public for review and contributions. Under the [source terms](LICENSE.md), you can clone, build, run, test and modify it locally to contribute. You retain ownership of your contributions. Independent reuse, deployment or redistribution beyond those rights requires prior written permission. [Third-party material](THIRD_PARTY_NOTICES.md) has its own terms.

[Releases](https://github.com/blockoutproject/blockout/releases) · [HTTP contracts](specs/003-shared-quality/contracts/README.md)

## Local development

Run commands from the repository root with Node 24 and npm 12. Install the workspace dependencies once with `npm ci --no-audit --no-fund`.

Choose a [focused check](#verification) for your change. Documentation, OpenAPI linting and mobile unit tests need only Node and npm. Java checks use Temurin 25 and the included Maven wrapper. Keep Docker running for integration tests.

### Local PostgreSQL

To run the backend locally, start PostgreSQL with Docker Compose v2 and apply the schema.

```sh
docker compose up -d --wait
LIQUIBASE_URL=jdbc:postgresql://localhost:5432/blockout \
LIQUIBASE_USERNAME=blockout_migration \
LIQUIBASE_PASSWORD=local-migration-only \
npx nx run backend:migrate
```

Compose starts PostgreSQL on loopback and retains its named volume. If port 5432 is taken, set `POSTGRES_PORT` for Compose and update both local JDBC URLs. [Role initialization](infra/postgres/init-roles.sql) runs on an empty volume. The application uses the restricted role and validates the migrated schema at startup.

### Application processes

#### Backend

Copy the backend [environment example](apps/backend/.env.example) to `apps/backend/.env.local`. Export the file before launching Spring.

```sh
set -a
. apps/backend/.env.local
set +a
(umask 077 && npx nx run backend:serve)
```

Keep the backend’s [cleanup log](specs/005-accounts-identity/plan.md#erasure-and-manual-resolution) private. The default directory is `logs/` in the working directory. Check permissions on existing files and directories before startup.

The backend defaults to port 8080. For authenticated development, configure the authorized issuer, audiences and client IDs.

#### Collector

For a local check with synthetic data, use the [collector integration suite](specs/002-sporting-data/quickstart.md#collector-to-sporting-boundary).

To run the scheduler, start the backend first. Copy the [collector environment example](apps/collector/.env.example) to `apps/collector/.env.local`, configure an authorized OAuth client and export the file in a separate terminal. Running `npx nx run collector:serve` can contact the configured sports and geocoding providers.

#### Mobile

Copy the [mobile environment example](apps/mobile/.env.example) to `apps/mobile/.env.local`. Expo loads it automatically. For an Android emulator, set `EXPO_PUBLIC_API_URL=http://10.0.2.2:8080` in that file. Use the Android SDK and JDK 21 for Android builds, or Xcode 26.4 or later for iOS.

```sh
npx nx run mobile:android  # Android emulator
npx nx run mobile:ios      # iOS simulator
npx nx run mobile:serve    # Metro for an installed development build
```

Rebuild native development clients after changes to native dependencies or build inputs. Use [Expo Prebuild](https://docs.expo.dev/workflow/continuous-native-generation/) to regenerate native projects when needed.

### Local search infrastructure

See the [F04 search setup](specs/008-search-discovery/quickstart.md#local-search-infrastructure) for the optional OpenSearch service, TLS renewal and focused checks.

### Native UI checks

Use the [F13 native quickstart](specs/003-shared-quality/quickstart.md#native-ui-and-approved-design) for applicable design and accessibility checks. [agent-device](https://agent-device.dev/docs/installation) is an optional tool for emulator and simulator checks.

## Verification

After [installing dependencies](#local-development), run the checks relevant to your change.

- Formatting, including documentation - `npm run format:check`
- OpenAPI sources - `npm run lint:contracts`
- Mobile unit tests - `npx nx run mobile:test`
- Backend or collector - `npx nx run backend:test` or `npx nx run collector:test`

For the full local check, including generated consumers and application tests, run `npm run verify` and `git diff --check`. The [CI workflow](.github/workflows/ci.yml) runs affected application checks on pull requests and the full suite on integration pushes. The required check is `verify`.

### Code readability

Use the configured formatters and linters. Keep documentation with the code it explains. Use a plain hyphen in project-authored labels, comments and test names, and preserve provider punctuation.

In mobile source, use relative imports within a feature or shared module and `@/` across module boundaries. Keep shared application code independent of features, route API calls through the shared transport, and use kebab-case basenames with Expo Router's reserved filenames and platform suffixes.

## Specifications

Start with the relevant specification, then use its plan, contracts and quickstart for implementation and verification. See the [source layout](specs/003-shared-quality/plan.md#source-code-repository-root) and [constitution](.specify/memory/constitution.md) for shared context.

When using Spec Kit on an existing feature, set `SPECIFY_FEATURE_DIRECTORY` to its directory, for example `specs/003-shared-quality` for F13. Check `specify version` against the [tracked version](.specify/init-options.json). Maintainers follow the [official upgrade guide](https://github.github.io/spec-kit/upgrade.html) and update the bundled workflow separately with `specify workflow update speckit`.

| Scope | Owning specification                                                                                 |
| ----- | ---------------------------------------------------------------------------------------------------- |
| F01   | [Source acquisition and observation reliability](specs/001-source-acquisition/spec.md)               |
| F02   | [Sporting data, identity and lifecycle](specs/002-sporting-data/spec.md)                             |
| F03   | [Sporting consultation](specs/007-sporting-consultation/spec.md)                                     |
| F04   | [Search and discovery](specs/008-search-discovery/spec.md)                                           |
| F05   | [Accounts and identity](specs/005-accounts-identity/spec.md)                                         |
| F06   | [Following and personal feed](specs/009-following-personal-feed/spec.md)                             |
| F07   | [Notifications and delivery](specs/011-notifications-delivery/spec.md)                               |
| F08   | [Live contributions and moderation](specs/010-live-contributions-moderation/spec.md)                 |
| F09   | [Pro subscriptions](specs/006-pro-subscriptions/spec.md)                                             |
| F10   | [Reports and feature suggestions](specs/012-reports-feature-suggestions/spec.md)                     |
| F11   | [Advertising, privacy and legal](specs/004-advertising-privacy-legal/spec.md)                        |
| F12   | [Shared administration and access configuration](specs/013-administration-app-configuration/spec.md) |
| F13   | [Shared application quality](specs/003-shared-quality/spec.md)                                       |
| F14   | [V1-to-V2 transition](specs/014-v1-v2-transition/spec.md)                                            |
| F15   | [In-app announcements](specs/015-in-app-announcements/spec.md)                                       |

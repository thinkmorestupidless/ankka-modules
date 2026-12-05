# Implementation Plan: Drift corrections, money and security

**Branch**: `034-drift-corrections` | **Date**: 2026-12-04 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `specs/034-drift-corrections/spec.md`. The original is read at
`origin/main` `3eac7e33a`.

## Summary

Seventeen corrections in six groups, each verified against both codebases (research.md). Deposits:
an abandon becomes a mark on the payment; a failed or expired deposit's workflow pauses so a late
capture credits once (R1, R2); Gigadat's webhook reads the reference Gigadat sends and refuses
senders outside its source addresses (R3, R4); a deposit captured over a limit follows the brand's
setting in responsible gambling and always opens a case, and one for a player on a break or
self-excluded is refused and opens a case of a new kind (R5, R6). Free rounds: a credit with no
debit takes the session's grant; `finished` becomes a status in game-provider and rewards; a
recurring timer finalises a partly played reward five minutes after the provider says finished; a
payment clock pays a finalisation that was interrupted (R7 to R11). Wagering: the ticket carries
the kind of game (R15). Callers: `Routes.service()` is deleted and 24 sites name their callers,
held by a source scan (R13). Addresses: one `CallerAddress` in the contract reads the last
forwarded entry (R12). The realm's lockout is set and converged (R14). `players` serves
game-provider the two reads it has always been refused (R16).

## Technical Context

**Language/Version**: Scala 3 (the contract, wallet, responsible-gambling, merchant, psp-gateway,
ingest, players, attribution, game-provider, rewards, the simulator, `provider-core`, the house
provider, the modules tool; the 13 services whose ACLs change); TypeScript (the player SDK's route
row and doubles, the backoffice's one setting and case fields); Go (the Gigadat stub under
`tests/stubs/`).

**Primary Dependencies**: ankka SDK 0.18.0 in every build (spec 031): recurring timers
(`createRecurringTimer`), workflow pauses, `Caller` and `Acl`. Keycloak 26.0.7 admin REST API for
the realm.

**Storage**: no new store. Stored types that gain optional fields or cases: merchant's `Payment`
(one event, five state fields), the wallet's `DepositFlow`, responsible gambling's `BrandSettings`
and `RgCase`, rewards' `FreeRoundsState` (data-model.md). Every addition reads an old journal
unchanged.

**Testing**: munit and the testkit's `GherkinSuite` per service at the three house levels (unit
kit, bound features, the integration kit over Postgres); the contract's unit suites and its new
source scan; the modules tool's `ManifestFeatures` and `ReadinessSuite`; vitest for the SDK and the
backoffice, playwright-bdd over the doubles. FR-016's failing-first test per correction is named in
*Where each scenario is bound*.

**Target Platform**: ankka installations (dev-kind, gke); the `eitheror` and `casino-<slug>` realms.

**Project Type**: corrections across a brand's services, two shared projects (`payments`,
`games`), the contract and the modules tool.

**Performance Goals**: a reward is finalised within 8 minutes of its provider finishing (SC-003's
ten); the provider ask stays inside the 2 s request bound so a timer batch never waits on it;
naming callers adds no call.

**Constraints**: the contract publishes before any service builds (`Routes.service` is deleted, so
every service compiles against the new contract). Rewards is applied before, or with,
game-provider (R8). No order of applying services breaks a brand for FR-011 (R13). Nothing here
runs the original; recordings the wire changes touch are a follow-up, except the simulator's,
which are retaken from the standalone `fake-st8`.

**Scale/Scope**: 24 ACL sites in 13 services; about 60 new or changed scenarios in 16 feature
files; amendments to specs 001 to 008, 010 to 012, 014, 017, 020, 022, 026 and 030.

## Constitution Check

| Principle | Holds? |
|---|---|
| I. The original is the specification | Yes. Each correction restores the original's behaviour at `3eac7e33a`; the eight places this differs are named under *Changes from the original* in the spec, each with its reason. |
| II. Money is exact, the wallet is the ledger | Yes. A late capture credits under the payment's key; the payment clock pays under `<reward>/<step>`; the case's id is derived from the payment's. No service gains a balance. |
| III. A brand is a project | Strengthened: a service route names its callers; nothing is admitted for being in the project. |
| IV. Commands over HTTP, facts over topics | Yes. One new command route (wallet to responsible gambling), two new reads (game-provider to players); the case is published as the existing `rg_case_opened`. |
| V. Personal data | The deposit's customer address and the session's address are already `Personal`; the case carries the payment id and amount, no new personal field. |
| VI. Scala by default | Yes; TypeScript only where it already is. |
| VII. Specs in the domain's words | Scenarios are in the features; the checker is green. |

No violation to justify. Re-checked after design: unchanged.

## Project Structure

### Documentation (this feature)

```text
specs/034-drift-corrections/
├── spec.md
├── plan.md
├── research.md            # verdicts and decisions R1 to R18
├── research/              # the evidence: deposits.md, free-rounds.md, callers.md
├── drift/                 # the per-commit analysis the spec started from
├── data-model.md
├── quickstart.md
├── contracts/
│   ├── wire.md            # every route, field, setting and fact that changes
│   ├── callers.md         # the 24 sites and who each admits
│   └── amendments.md      # the text each earlier spec gains
└── tasks.md               # /speckit-tasks
```

### Source code

```text
contract/                      Routes (service() deleted, serviceOf checked, granted, serviceNamed
                               with names), http/CallerAddress, access/routes.md, keys.md;
                               test: ServiceRouteScan, CallerAddressSuite, AccessFeatures
tools/modules/                 Readiness (two tool-side conditions), Values (trust-test-address),
                               Realm.protect and RealmAdmin.updateRealm; ManifestFeatures
brands/_realm/                 eitheror-operators.json, casino-template.json
installation/overlays/         settings.env: GIGADAT_WEBHOOK_SOURCE_IPS, TRUST_TEST_ADDRESS (dev-kind)
shared/payments/manifest.json  GIGADAT_WEBHOOK_SOURCE_IPS
shared/games/manifest.json     PROVIDER_GAMES
modules/core/module.json       players: CASINO_TRUST_TEST_IP_HEADER
services/merchant/             Payment (Abandoned, superseded*), Commands.abandon, DepositWorkflow
                               (pause, late capture), CaptureRoutes, PaymentRead, OutcomeReporter
services/psp-gateway/          Settings, Cidr, WebhooksEndpoint, providers/gigadat
services/ingest/               Described.Payment, openapi.player.json, Shape.clientIp
services/wallet/               DepositWorkflow (open-case), ResponsibleGambling, ServiceEndpoint ACLs
services/responsible-gambling/ BrandSettings, RgCase, ProfileEntity.openDepositCase, deposit-cases route
services/game-provider/        Callbacks.credit, Settlement.creditOnly, MoneyMoves, St8Adapter,
                               catalogue/ContributionKind, Launch, NeighbourPaths
services/rewards/              BonusStatus, FreeRounds.pollStep, Settlement.finished,
                               Reward.providerFinished, Clocks (Provider, Payment), Settings
services/players/              game-profile and recently-played for game-provider; CallerAddress at
                               four sites; DepositRoutes customerIp; Settings.trustTestAddress
services/attribution/          TrackEndpoint (CallerAddress); erasure ACL
services/game-provider-simulator/, provider-core/   free-round shapes, `finished`
services/provider/             GamesEndpoint ACL (PROVIDER_GAMES)
services/{engagement,kyc,payouts,exchange,support-agent}/   ACLs only
services/backoffice/           protection-settings.tsx, rg types, routes.ts, messages
sdk/player/                    core/routes.ts (visitor on startDeposit), testing/doubles.ts,
                               generated shapes
tests/stubs/gigadat/, tests/port/simulator/
```

**Structure Decision**: no new service, project or module. Each correction lands in the service
that owns the behaviour, in that service's existing packages.

## Order

1. **The contract** (`CallerAddress`, the `Routes` changes, the scan): publishes first.
2. **Six independent groups**, in any order or in parallel, each its own user story:
   US1 deposits (merchant; psp-gateway; wallet with responsible-gambling and the backoffice),
   US2 free rounds (rewards before game-provider; the simulator), US3 wagering (game-provider),
   US4 callers (every service's ACLs), US5 addresses (players, ingest, attribution, SDK), US6 the
   realm (the modules tool). FR-018 goes with US2: it is what lets the provider's profile read be
   answered while free rounds are created.
3. **Amendments** to the earlier specs' text, with the code that makes each true.

## Where each scenario is bound

FR-016 asks that each correction leave a test that fails on today's code. **F** marks it.

| Feature file: scenario (shortened) | Bound in | Level |
|---|---|---|
| payments/deposits: abandoning leaves the payment open **F** | merchant `features/DepositsFeatures`, `it/DepositWorkflowSuite` (today asserts `FAILED player_abandoned`) | bound features, integration |
| payments/deposits: a capture for an abandoned payment **F**; for a failed or expired one **F**; an abandoned one expires | merchant `it/DepositWorkflowSuite`, `payments/PaymentSuite` | integration, unit |
| payments/providers: either name finds the session **F**; outside the source addresses **F**; inside; none configured | psp-gateway `providers/GigadatSuite`, `features/ProvidersFeatures`, `it/WebhookSuite`, `CidrSuite` | unit, bound features, integration |
| payments/withdrawal-payments: a withdrawal named as transaction **F** | psp-gateway `features/WithdrawalPaymentsFeatures` | bound features |
| brands/manifest: an unsigned provider with no source addresses **F**; marked for tests **F** | tools/modules `ManifestFeatures`, `ReadinessSuite` | unit |
| responsible-gambling/deposits: credited with a case **F**; refused with a case **F**; chosen neither; arriving again; on a break or self-excluded **F** | responsible-gambling `features/DepositsFeatures`, `ProfileEntitySuite`; wallet `it/ResponsibleGamblingItSuite`, `features/DepositsFeatures` | bound features, unit, integration |
| backoffice/configuration: an operator chooses credit or refuse | backoffice `tests/features/steps/configuration.steps.ts` | playwright-bdd over doubles |
| game-provider/rounds: a credit with no debit **F** | game-provider `rounds/SettlementSuite`, `features/RoundFeatures` | unit, bound features |
| game-provider/free-rounds: read as finished **F** | game-provider `provider/St8ProtocolSuite`, `features/FreeRoundsFeatures` | unit, bound features |
| game-provider/rounds: the kind of game **F**; no kind; every category; a category that is a kind | game-provider `catalogue/ContributionKindSuite`, `features/LaunchFeatures` | unit, bound features |
| game-provider/reads: a profile read answered from the player records **F** | game-provider `features/ReadsFeatures`; players `it/SmokeSuite` (the route, as `Service(brand, "game-provider")` and as another service) | bound features, integration |
| players/games-played: reported launched is listed **F** | players `features/GamesPlayedFeatures` | bound features |
| rewards/free-rounds: finished for five minutes **F**; less than five; a batch **F**; payment did not start **F**; already paid; finished stays live **F**; nothing played | rewards `reward/SettlementSuite`, `reward/ClocksSuite`, `features/FreeRoundsFeatures`, `it/ClockSuite` (stops the service between finalise and pay) | unit, bound features, integration |
| simulator/catalogue-and-free-rounds: three scenarios | simulator `steps/CatalogueFeatures`, `st8/WireSuite`; `port/OperatorApiParitySuite` over the retaken recording | bound features, parity |
| brands/access: refused by a part that does not name it; the internet-facing parts refused the wallet **F**; no route admits by project **F**; a route nothing calls | contract `steps/AccessFeatures`, `access/ServiceRouteScan`; wallet `features/RouteFeatures` | unit, source scan, bound features |
| brands/access: the realm's lockout **F**; the player realm; an existing realm converged **F** | tools/modules `RealmSuite` over `InMemoryRealms`, reading the two JSON files | unit |
| players/caller-address: five scenarios **F** (a forged first entry is believed today) | contract `http/CallerAddressSuite`; players `features/CallerAddressFeatures`, `it/RegistrationSuite` | unit, bound features, integration |
| payments/cashier: the customer address **F**; players/deposit-start: carries the player's address **F** | ingest `it/CashierSuite`; players `features/DepositStartFeatures`; sdk `tests/server` | integration, bound features, vitest |
| attribution/landing: a click's address **F** | attribution `it/LandingSuite` | integration |

SC-006's second half (every call made today is still admitted) is held by one new case in each
changed callee's kit, calling each newly named route as each caller contracts/callers.md names.

## Recordings and parity

- Replayed unchanged: every recording under `tests/port/` except the simulator's below. The
  players recordings send one forwarded entry as a local caller, which R12 reads as before.
- Retaken in this build: `tests/port/simulator/OperatorApi_BonusLifecycle.json` and the free-spin
  instruction recordings, from the original's standalone `tests/fake-st8` at `3eac7e33a` (R11).
- Not retaken here (follow-up, needs the original run locally): merchant's abandon and payment
  read, psp-gateway's Gigadat webhook. Their parity tests are marked as a named divergence until
  then, as each service's `port/` suite marks one today.

## Complexity Tracking

No constitution violation. Two things are larger than "a correction" and are kept because splitting
them would leave the hole open: FR-011 touches 13 services (mechanical, held by the compiler and
the scan), and FR-004 spans the wallet, responsible gambling and the backoffice (the decision of
2026-12-04 made it a setting).

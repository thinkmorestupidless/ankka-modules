# Tasks: Drift corrections, money and security

**Input**: `specs/034-drift-corrections/` (spec.md, plan.md, research.md and `research/`,
data-model.md, contracts/, quickstart.md)

**Tests**: required (spec FR-016). Each correction's test is written first and seen to fail on
today's code; the task that names it says which. Every scenario the spec names is bound in the
suite plan.md's table names; a scenario with no steps fails its suite.

**Conventions**: publish the contract under `CASINO_VERSION=0.2.0-034-SNAPSHOT` (other worktrees
overwrite the shared snapshot); commit through a private `GIT_INDEX_FILE` when agents run in
parallel; never check out, modify or run `eitheror-platform` (read it through `origin/main` at
`3eac7e33a`); no kind locally (`ankka local up` or the kits). `S/<svc>` is
`services/<svc>/src/main/scala/io/eitheror/casino/<package>`, `T/<svc>` its `src/test` twin. Where
a `file:line` is needed, `research/*.md` has it. Amendments to earlier specs are made in the task
that makes them true, as dated notes (contracts/amendments.md).

## Format: `[ID] [P?] [Story] Description`

## Phase 1: Setup

- [ ] T001 Set `CASINO_VERSION=0.2.0-034-SNAPSHOT` for every `just service` run of this branch and confirm `justfile` honours it; note it at the top of `specs/034-drift-corrections/quickstart.md`
- [ ] T002 [P] Check research R2's cost: read ankka 0.18's documentation (`search_docs`/`read_doc`: workflows, pause) and source for what a paused workflow holds and whether paused workflows are bounded; record the answer under *Checks the build makes* in `specs/034-drift-corrections/research.md`. If a paused workflow has a cost that grows without bound, stop and ask the person before T020 (an expiry of the pause is a decision)
- [ ] T003 [P] Check research R14: against the dev installation's Keycloak (or `StateIt`'s Keycloak 26.0.7 container if no installation is up), send a partial `PUT /admin/realms/{realm}` with two of R14's keys and read the realm back; record in `research.md` whether the other settings survived, and so whether `updateRealm` sends a patch or read-merge-put

## Phase 2: Foundational (the contract; blocks every story)

- [ ] T004 Write `contract/src/test/scala/io/eitheror/casino/contract/http/CallerAddressSuite.scala` from research R12's table: test header honoured only when trusted; last forwarded entry for the gateway, a machine and any other service; `x-real-ip` believed only from `Service(ownProject, "player-site")` and a local caller; empty and blank entries; a forged first entry never wins. It fails to compile until T005
- [ ] T005 Implement `contract/src/main/scala/io/eitheror/casino/contract/http/CallerAddress.scala` (`TrustTestHeaderEnv`, `trustTestHeader`, `Forwarders`, `resolve`) per research/callers.md FR-012 §2; T004 passes
- [ ] T006 Write `contract/src/test/scala/io/eitheror/casino/contract/access/ServiceRouteScan.scala`: walks `services/*/src/main/**/*.scala` from the repository root and reports every `Callers.anyInProject`, `Callers.anyService`, `CallerMatcher.AnyInProject`, `Routes.service(`, and an ACL pattern matching `Caller.Service(` with `_` in the name position; a test asserts the list is empty. Run it: it must list the 24 sites of `contracts/callers.md` (FR-016's failing test for FR-011). Leave the assertion failing-but-ignored with the count until T060
- [ ] T007 In `contract/src/main/scala/io/eitheror/casino/contract/access/Routes.scala`: add `granted(route: GrantTarget.Route, inProject: String*)`; add `serviceNamed(project, names: Set[String], grantedRoute)` and its test overload; make `serviceOf` refuse a name that is no service of `Layout.Modules`; keep `service()` and `projectOrPaymentsOperator` for now, marked `@deprecated("spec 034: name the callers")` so every remaining use shows in each service's build. Extend `RoutesSuite` with the unit cases (unknown name refused, granted with and without in-project names, `serviceNamed` refusing an unnamed service of the project)
- [ ] T008 Bind in `contract/src/test/scala/io/eitheror/casino/contract/steps/AccessFeatures.scala`: "one part of a brand is refused by a part that does not name it" and "a service route nothing calls admits no part of the brand"; change the two existing bindings that use `Routes.service()` to a named route (plan, *Where each scenario is bound*)
- [ ] T009 `sbt contract/publishLocal` under the branch's version and confirm one service (`just service wallet compile`) builds against it with deprecation warnings only

## Phase 3: User Story 1 - Money a provider has taken reaches the player (P1)

**Goal**: an abandon does not end a payment; a late capture credits once; Gigadat's webhook finds
its payment; a deposit captured over a limit follows the brand's setting and always opens a case.

**Independent test**: quickstart §2, the merchant, psp-gateway, wallet and responsible-gambling lines.

### merchant: abandon and late capture (FR-001, FR-002; research R1, R2)

- [ ] T010 [US1] In `T/merchant/it/DepositWorkflowSuite.scala` and `T/merchant/payments/PaymentSuite.scala`, write the failing cases: abandon leaves the payment open with `abandonedAt` and reports no outcome (today: `FAILED player_abandoned`); a capture for an abandoned, a failed and an expired payment credits the wallet once under the payment id and the read carries `superseded*`; a second such capture is a repeat; a failure after a capture changes nothing; an abandoned payment expires at its deadline. Run them and record that they fail
- [ ] T011 [US1] `S/merchant/payments/Payment.scala`: command `abandon(at)`, event `PaymentEvent.Abandoned(at)` with its codec and manifest in the service's codecs, `abandonedAt` and the four `superseded*` state fields (data-model.md); `capture` accepts a failed or expired payment and its fold moves the failure to `superseded*`. `PaymentSuite` proves an old journal (no new fields, a `Failed(player_abandoned)`) reads unchanged
- [ ] T012 [US1] `S/merchant/cashier/Commands.scala`: `abandon` calls `Payment.abandon`, not the workflow, and returns the read. `S/merchant/deposits/OutcomeReporter.scala`: nothing for `Abandoned`; the old `Failed(player_abandoned)` mapping stays (`OutcomeReporterSuite`)
- [ ] T013 [US1] `S/merchant/deposits/DepositWorkflow.scala`: `recordFailureStep` and `expireStep` pause instead of `thenEnd`; `capture` is admitted while open, failed or expired and runs `recordCaptureStep` then `creditStep`; captured, credit-refused and no-brand states still reply the current state. `S/merchant/api/CaptureRoutes.scala`: delete the early acknowledge for an ended payment. T010's integration cases pass
- [ ] T014 [US1] `S/merchant/payments/PaymentRead.scala` and `PaymentsView.scala`: the read gains `abandonedAt` and `superseded*`; `Captured` clears the row's failure columns. Bind `features/payments/deposits.feature`'s four new or changed scenarios in `T/merchant/features/DepositsFeatures.scala`
- [ ] T015 [US1] `services/ingest/src/main/scala/io/eitheror/casino/ingest/api/Described.scala`: `Payment` gains the four fields (and T027's `credit`, `creditReason`); `just describe ingest` rewrites `services/ingest/openapi.player.json`; `just player-sdk-generate`; `sdk/player/src/testing/doubles.ts` answers the open payment with `abandonedAt` on abandon; `sdk/player/tests/unit/deposit.test.ts` and `tests/features/deposit.steps.ts` follow. `just describe-check ingest` and `just player-sdk-test` pass
- [ ] T016 [US1] Mark the abandon and payment-read recordings in `services/merchant/src/test/.../port/Parity.scala` as a named divergence ("spec 034: retaken at the new pin"), as the suite marks one today, and list them in `tests/port/README.md` under a new heading *To retake at 3eac7e33a*. Amend spec 004 (FR-019, FR-024, the edge case, `contracts/commands.md`, `facts.md`, `data-model.md`)

### psp-gateway: Gigadat (FR-003, FR-013; research R3, R4)

- [ ] T017 [P] [US1] Write the failing tests: `T/psp-gateway/providers/GigadatSuite.scala` (found by `transaction`, by `transactionId`, the `cookie` field not a token), new `T/psp-gateway/CidrSuite.scala` (IPv4, IPv6, a bare address, malformed entries), `SettingsSuite` (empty list off, malformed refuses to start), `it/WebhookSuite.scala` (403 `forbidden` from outside a configured list and nothing moves; applied from inside; applied with none configured). Run and record the failures
- [ ] T018 [US1] `S/psp-gateway/providers/gigadat/Gigadat.scala` and `api/WebhooksEndpoint.scala`: collect both query parameters; `locate` and `locatePayout` read `transaction` then `transactionId`; stop reading `cookie` as a token
- [ ] T019 [US1] New `S/psp-gateway/Cidr.scala` (pure: parse, contains); `Settings.scala`: `gigadatWebhookSources` from `GIGADAT_WEBHOOK_SOURCE_IPS`, a `Left` naming the variable when malformed, one warning at start when empty; `WebhooksEndpoint` on `/gigadat`, before `locate`: when the list is non-empty and `CallerAddress.resolve(caller, project, header, false)` is absent or outside it, `403` text `forbidden`, the address logged
- [ ] T020 [US1] Bind `features/payments/providers.feature`'s four scenarios and `withdrawal-payments.feature`'s one in `T/psp-gateway/features/`; update `tests/stubs/gigadat/provider.go` and its README to send `?transaction=`; add `GIGADAT_WEBHOOK_SOURCE_IPS` to `shared/payments/manifest.json` (`setting:`), `tests/fixtures/manifests/shared-payments.json`, both `installation/overlays/*/settings.env` (empty) and `installation/README.md`. Mark Gigadat's webhook recordings as a named divergence to retake (as T016). Amend spec 005 (the open decision, Divergences, `contracts/routes.md`)
- [ ] T021 [P] [US1] `tools/modules/src/main/scala/io/eitheror/casino/modules/Readiness.scala`: a tool-side condition from the installation's settings: `GIGADAT_BASE_URL` set and `GIGADAT_WEBHOOK_SOURCE_IPS` empty or malformed refuses a real-money brand, named "the payment provider's source addresses". Failing test first in `ReadinessSuite`; bind the outline's new row of `features/brands/manifest.feature` in `ManifestFeatures.scala` with a fixture under `tests/fixtures/installations/`. Amend spec 001's readiness text

### wallet, responsible gambling, backoffice: a captured deposit that should not be credited (FR-004, FR-017; research R5, R6)

- [ ] T022 [US1] Write the failing tests: `T/responsible-gambling/features/DepositsFeatures.scala` binds the five new scenarios and the changed one of `features/responsible-gambling/deposits.feature`; `ProfileEntitySuite` (a deposit case opened once per payment, both types, `trigger = system`, no `closesAt`); `T/wallet/it/ResponsibleGamblingItSuite.scala` (over limit with `credit`: credited, counted toward the limit, case asked for once; with `refuse`: `OVER_LIMIT`, no balance change, case asked for; break and exclusion: refused whatever the setting, case asked for; the case call failing is retried and the outcome is answered meanwhile; a redelivered capture opens no second case). Run and record the failures
- [ ] T023 [US1] `S/responsible-gambling/settings/BrandSettingsEntity.scala`: `capturedOverLimit` (`credit` default, `refuse`), validated on change (`400 invalid_setting`), in `GET`/`PUT …/rg/settings` and the settings audit (`facts/Facts.scala`). `/may-deposit`'s `over_limit` answer gains `captured`
- [ ] T024 [US1] `S/responsible-gambling/profile/Model.scala`, `ProfileEntity.scala`, `cases/CasesView.scala`: `RgCase` gains `paymentId`, `amount`, `currency`, `credited` (optional, with codecs reading old events); case types `deposit_limit` (by the system) and `deposit_refused`; `openDepositCase` with the id derived from the payment id, replying the existing case on a repeat; `rg_case_opened` published as for any case. `api/Endpoints.scala`: `POST …/rg/deposit-cases` under `Routes.serviceOf("wallet")` (contracts/wire.md)
- [ ] T025 [US1] `S/wallet/api/ResponsibleGambling.scala`: `RgAnswer.OverLimit` carries `captured` (absent reads `credit`); a client call for `deposit-cases`. `S/wallet/deposits/DepositWorkflow.scala` and `DepositFlow`: the flow of data-model.md (`breach`, `caseOpened`; `open-case` as a durable step with backoff after the outcome is recorded). The kit's fake responsible gambling serves the new route. T022's wallet cases pass
- [ ] T026 [P] [US1] Confirm no consumer reacts to the new case types: add a case each to `T/engagement` (nothing sent, nothing suppressed for `deposit_limit` and `deposit_refused`) and `T/reporting` (counted as cases, not as exclusions or breaks); fix either if it does
- [ ] T027 [US1] The payment's read for a captured, uncredited deposit: `S/merchant/payments/PaymentRead.scala` gains `credit: "refused"` and `creditReason` when the wallet refused finally (with T015's describe and generate); `sdk/player/src/core/deposit.ts` shows the deposit as not credited with the reason, with a unit test and the message in the reference site
- [ ] T028 [US1] Backoffice: `services/backoffice/src/web/areas/configuration/protection-settings.tsx` gains the credit-or-refuse choice saved through `rg.putSettings`; `src/web/areas/protection/rg.ts` types and the case list and detail show the payment, amount and whether it was credited; `src/server/routes.ts`; `src/shared/messages/en.ts`; `tests/a11y/seed.json` if it lists case types. Bind `features/backoffice/configuration.feature`'s scenario in `tests/features/steps/configuration.steps.ts`
- [ ] T029 [US1] Amend specs 002 (FR-022, `contracts/routes.md`, `wire.md`), 004 (FR-021), 010 (FR-013, FR-026, `contracts/routes.md`) per contracts/amendments.md, the automatic refund's sentence included

**Checkpoint**: US1 stands alone: `just service merchant test`, `psp-gateway`, `wallet`, `responsible-gambling`.

## Phase 4: User Story 2 - Free rounds pay what they owe (P1)

**Goal**: a win with no bet goes to the reward; `finished` finalises a partly played reward; an
interrupted finalisation is paid; the provider's profile read is answered.

**Independent test**: quickstart §2, the rewards, game-provider and simulator lines.

- [ ] T030 [P] [US2] Write the failing tests in rewards: `T/rewards/reward/SettlementSuite.scala` (`finished`: first sighting, waiting, due, not partly played, already finalised, nothing won), `reward/ClocksSuite.scala` (`Provider` set on a counted round with rounds remaining and cancelled at finalisation; `Payment` set from `FreeRoundsFinalised` with an amount and not cancelled by the ending that follows), `it/ClockSuite.scala` (a reward finalised at expiry with `WalletSteps` unwired is paid once after wiring; stopped at each point of research R10's list and started again, paid exactly once; a reward already paid pays nothing more), `clients/ClientsSuite.scala` and `it/FreeRoundsSuite.scala` (a create answered `processing` then read `finished` stays live and is not cancelled). Run and record the failures
- [ ] T031 [US2] `S/rewards/clients/GameProvider.scala`, `steps/FreeRounds.scala`: `BonusStatus.Finished`, playable; `pollStep` treats `Active` or `Finished` as confirmed
- [ ] T032 [US2] `S/rewards/reward/Model.scala`, `Reward.scala`, `Settlement.scala`, `Settings.scala`: `FreeRoundsState.providerSince` from the fold of `ProviderStatusRecorded`; `Settlement.finished`; the command `providerFinished`; `finishedEvery = 2 minutes`, `finishedGrace = 5 minutes` (research R9)
- [ ] T033 [US2] `S/rewards/reward/Clocks.scala`: `Clock.Provider` (recurring, `TimerChange.Recur`) and `Clock.Payment`; `changes`, `onDue` (`Fire.AskProvider`, `Fire.Pay`) and `ClockTimer.due` per research R9 and R10: the provider ask inside `Settings.requestBound`, never retried in the handler, always done; `Fire.Pay` throws to be retried until `WalletSteps.current.pay` returns; the endings cancel every clock except `Payment`. T030 passes
- [ ] T034 [US2] Bind `features/rewards/free-rounds.feature`'s seven new scenarios in `T/rewards/features/FreeRoundsFeatures.scala`; `it/FakeGameProvider.scala` answers a status per reward. Amend spec 011 (FR-023, FR-024, `data-model.md`)
- [ ] T035 [P] [US2] Write the failing tests in game-provider: `T/game-provider/rounds/SettlementSuite.scala` (`creditOnly`: the session's grant for a non-zero credit on an untagged round with no debit answered ok; none for a second win on a real-money round, a zero credit, a session with no grant), `features/RoundFeatures.scala` binding "a credit with no debit in its round…" (today the wallet is asked for a provider credit), `provider/St8ProtocolSuite.scala` (`finished` read as `finished`). Run and record the failures
- [ ] T036 [US2] `S/game-provider/api/callbacks/Callbacks.scala` (pass the ticket's grant in the credit's job), `rounds/Settlement.scala` (`creditOnly`), `rounds/MoneyMoves.scala` (tag the round as `debit` does, no wallet call); `provider/ProviderAdapter.scala` and `provider/st8/St8Adapter.scala` (`BonusStatus.Finished`). Bind `features/game-provider/free-rounds.feature`'s changed and new scenario. Amend spec 003 (FR-013, FR-014, FR-025, `contracts/provider-api.md`, `callbacks.md`). Note in `specs/034-drift-corrections/quickstart.md` and the pull request: rewards (T031) is applied before or with game-provider
- [ ] T037 [P] [US2] Simulator and `provider-core` (FR-009; research R11): failing cases first in `T/game-provider-simulator/steps/CatalogueFeatures.scala`, `st8/WireSuite.scala`, `core/EntitySuite.scala`; then `S/game-provider-simulator/st8/Instructions.scala` (`free_credit`, the trailing zero, `batch`, `noDebit`, the answer's `trailingCredit`), `st8/OperatorApi.scala` (`{player, status}`), `provider-core/src/main/scala/.../st8/BonusBook.scala` (`finished` at zero, `Spend.all`) and its `TestGame`. Amend spec 020 (FR-007, FR-013, FR-014, `contracts/st8-wire.md`), naming `batch` and `noDebit` as new to the simulator
- [ ] T038 [US2] Retake `tests/port/simulator/OperatorApi_BonusLifecycle.json` and the free-spin instruction recordings from the original's standalone `tests/fake-st8` at `3eac7e33a`: build it from `git -C ../eitheror-platform archive origin/main tests/fake-st8` extracted into a new empty directory under the scratchpad (never the checkout), run it locally, record with the existing recorder, and update `tests/port/simulator/README.md` with the commit. `port/OperatorApiParitySuite` passes. If it cannot be built or run here, stop and say so; do not edit the recording by hand
- [ ] T039 [P] [US2] FR-018, failing first: `T/players/it/SmokeSuite.scala` calls `GET …/players/{id}/game-profile` and `POST …/recently-played` as `Service(brand, "game-provider")` (served) and as `Service(brand, "kyc")` (403); `T/players/features/GamesPlayedFeatures.scala` binds "a game the game provider reports launched…"; `T/game-provider/features/ReadsFeatures.scala` binds "a player profile read is answered from the brand's player records…" against a fake `players` serving only the new path
- [ ] T040 [US2] `S/players/api/Endpoints.scala` (service endpoint, `Routes.serviceOf("game-provider")`): the two routes of contracts/wire.md, the profile from the player's record, the recently-played write into the list the player's read serves. `S/game-provider/clients/Neighbours.scala`: `NeighbourPaths.profile` becomes `…/game-profile`; `PlayerProfile.dailyDepositLimit` removed. Amend specs 003 (`contracts/neighbours.md`) and 008 (`contracts/routes.md`)

**Checkpoint**: US2 stands alone: `just service rewards test`, `game-provider`, `game-provider-simulator`, `players`.

## Phase 5: User Story 3 - A bet counts at the brand's rate (P1)

**Independent test**: the table rate at 10%, a bet of 100 on a game listed under a table category moves wagering by 10.

- [ ] T041 [US3] Failing first: new `T/game-provider/catalogue/ContributionKindSuite.scala` with the whole table of research/free-rounds.md (21 categories to five kinds, six to none), the identity rule (`slots`, `table`, `live_dealer`, `poker`, `sports`, `bingo` map to themselves) and `pools` to none; `features/LaunchFeatures.scala` binds the four scenarios of `features/game-provider/rounds.feature` on the kind (today the bet reaches the fake wallet with "Video Slots"); `it/FakeWallet.scala` exposes the bet's `gameType` if it does not
- [ ] T042 [US3] New `S/game-provider/catalogue/ContributionKind.scala` (`of(category): Option[String]`); `api/Launch.scala`: the ticket's `gameCategory` is `ContributionKind.of` of the catalogue's category, while the game session opened at `players` and the round's `gameType` keep the catalogue's own. Amend spec 003 (FR-008, FR-012)
- [ ] T043 [P] [US3] In `T/wallet` add, if no case shows it, a bet with kind `table` at a rate of 10 contributing a tenth and a bet with no kind contributing in full (`features/wallet/restricted-funds.feature`'s existing scenarios; a unit case only)

## Phase 6: User Story 4 - A service route admits the callers it names (P1)

**Goal**: the 24 sites of `contracts/callers.md` name their callers; `Routes.service()` is gone.

**Independent test**: the scan lists nothing; the wallet's service routes answer 403 to the backoffice and the player site; every caller the table names is still served.

- [ ] T044 [US4] Failing first: `T/wallet/features/RouteFeatures.scala` binds "a part of a brand that faces the internet is refused the wallet's service routes with no sign-in": every route of `ServiceEndpoint` called as `Service(brand, "player-site")` and `Service(brand, "backoffice")` with no token is answered 403 (today: admitted)
- [ ] T045 [US4] `S/wallet/api/ServiceEndpoint.scala` and `WalletService.scala`: rows 15 to 21 of `contracts/callers.md`, route group by route group (`withAcl`), with `serviceNamed(ownProject, Set("exchange"), …)` for the non-player accounts and `Routes.granted(route)` for the two granted routes; `Acl.DenyAll` with a comment naming spec 002 on the routes nothing calls. Add to `it/WalletItSuite.scala` one case per route group calling as each caller the table names. Amend spec 002's service route table and spec 022 FR-013's note
- [ ] T046 [P] [US4] `S/players/api/Endpoints.scala`: rows 8 and 9 (`/roles` names the eleven services and `backoffice`; `/config/{name}` `rewards` and `backoffice`; `/modules` `backoffice`; `/status` the operator alone). `it/SmokeSuite.scala`: each named caller served, an unnamed service 403. Amend spec 008 `contracts/routes.md`
- [ ] T047 [P] [US4] `S/game-provider/api/Endpoints.scala` (row 4: `rewards`), `S/engagement/api/SendEndpoint.scala` (row 2: `playersOnly`), `S/attribution/api/AttributionEndpoint.scala` (row 1: `playersOnly`), `S/support-agent/api/ServiceEndpoint.scala` (row 14: `Acl.DenyAll`), `S/exchange/api/ServiceEndpoint.scala` (row 3), each with a kit case for its named caller and an unnamed one. Amend specs 003, 014, 012, 017
- [ ] T048 [P] [US4] The status routes and endpoint defaults: `S/kyc/api/ServiceEndpoint.scala` (rows 5, 6), `S/payouts/api/ServiceEndpoint.scala` (row 7), `S/responsible-gambling/api/Endpoints.scala` (rows 11, 12), `S/rewards/api/RewardsEndpoint.scala` (row 13): the operator's permission alone, endpoint defaults `Acl.DenyAll`. Confirm in `services/backoffice/src/server/` that each status read sends the operator's token (`proxy.ts`, `composite/freshness.ts`) and add a backoffice unit test that it does. Amend spec 030's research note
- [ ] T049 [P] [US4] Shared projects: `S/merchant/api/Endpoints.scala` (row 22) and `S/psp-gateway/api/OutcomesEndpoint.scala` (row 23) take `paymentsOperator` alone; `services/provider/src/main/scala/.../edge/games/GamesEndpoint.scala` (row 10) takes `serviceNamed("games", names)` with `names` from `PROVIDER_GAMES`, declared empty in `shared/games/manifest.json`, with a kit case (a named game served, an unnamed service of `games` refused, a local caller served). Amend specs 004, 005 and 026 `contracts/game-contract.md`
- [ ] T050 [US4] Delete `Routes.service` and `Routes.projectOrPaymentsOperator` from `contract/…/access/Routes.scala`; add the `Callers` column to `contract/access/routes.md` for its `service` rows; un-ignore `ServiceRouteScan`'s assertion and bind "no service route admits a caller for being part of the brand alone" to it in `AccessFeatures`. Publish the contract; every service compiles (`just build` and each `just service <name> compile`). Amend spec 001 (`contracts/routes.md` the `service` row, FR-020)

**Checkpoint**: `just test` (the scan is empty) and every service's kit.

## Phase 7: User Story 5 - A caller cannot choose where it appears to call from (P1)

**Independent test**: a registration with a forged first forwarded entry is judged by the last; Gigadat's source check (US1, T019) reads the same helper.

- [ ] T051 [US5] Failing first: new `T/players/features/CallerAddressFeatures.scala` binds the five scenarios of `features/players/caller-address.feature`; in `T/players/it/RegistrationSuite.scala` a registration from `X-Forwarded-For: <allowed country>, <refused country>` as `Caller.Gateway` is refused (today the first entry is believed and it is admitted)
- [ ] T052 [US5] `S/players`: delete `Geo.callerAddress`; `RegistrationRoutes`, `SessionRoutes`, `GeoEndpoint` and the session's recorded address call `CallerAddress.resolve(request.caller, settings.project, header, settings.trustTestAddress)` (each is given the request's caller); `Settings.trustTestAddress` from `CASINO_TRUST_TEST_IP_HEADER`, refusing to start when it and real money are both set. `it/Kit.scala` sets `trustTestAddress = true` for `registerFrom`; fix the suites research/callers.md lists (`RegistrationSuite:91`, `clients/ClientsSuite:155` replaced by the contract's suite). The players parity recordings replay unchanged. Amend spec 008
- [ ] T053 [P] [US5] `S/ingest/shape/Shape.scala` (`clientIp` through `CallerAddress.resolve(…, false)`) with `it/CashierSuite.scala`, `it/LeakSuite.scala` and `shape/ShapeSuite.scala` moved to the last entry; bind `features/payments/cashier.feature`'s scenario. `S/attribution/api/TrackEndpoint.scala` (`Clicks.firstAddress` removed; the body's `ip` and `country` believed only from a forwarder or a local caller) with `it/LandingSuite.scala`, `it/LeakSuite.scala`; bind `features/attribution/landing.feature`'s scenario. Amend specs 006 and 012
- [ ] T054 [US5] The deposit's customer address: `sdk/player/src/core/routes.ts` start-deposit row gains `visitor: true` (regenerate if the row is generated; a `tests/server` case that the visitor's address is forwarded on it); `S/players/api/DepositRoutes.scala` adds `customerIp` from `CallerAddress.resolve` of the deposit request to the cashier body (`clients/Ingest.scala`). Bind `features/players/deposit-start.feature`'s scenario in `T/players/features/DepositStartFeatures.scala`
- [ ] T055 [P] [US5] Marked for tests: `installation/overlays/dev-kind/settings.env` gains `TRUST_TEST_ADDRESS=true`; `tools/modules/…/Values.scala` derives `casino-trust-test-address`; `modules/core/module.json` binds it to `CASINO_TRUST_TEST_IP_HEADER` on `players` and declares the key; `contract/keys.md` gains its row; `Readiness`/`BrandCommands.realMoney` refuses a real-money brand on such an installation. Failing test first in `ReadinessSuite`; bind "an installation marked for tests is refused a brand marked for real money" in `ManifestFeatures.scala`; `just modules render goldvibe` shows the variable

## Phase 8: User Story 6 - The operators' realm locks out a guesser (P2)

- [ ] T056 [US6] Failing first: new `tools/modules/src/test/scala/io/eitheror/casino/modules/RealmSuite.scala` cases over `InMemoryRealms`: the two realm files carry R14's keys; `Realm.ensure` on a realm made without them sets each and reports `realm <name>: <key> set to <value>`; a second run reports nothing. Bind `features/brands/access.feature`'s three realm scenarios to them
- [ ] T057 [US6] `brands/_realm/eitheror-operators.json` (the eleven keys), `brands/_realm/casino-template.json` (`eventsExpiration`), the README's line that the tool sets a loosened setting back; `RealmAdmin.updateRealm` in `KeycloakAdmin` (patch or read-merge-put, by T003) and `InMemoryRealms`; `Realm.SignInProtection`, `Realm.protect`, called from `Realm.ensure` for `eitheror` and `casino-<slug>`; its doc comment amended. Amend spec 001

## Phase 9: Polish and cross-cutting

- [ ] T058 [P] Apply the remaining rows of `contracts/amendments.md` not made in a task above; for spec 030 `parity.md:102`, first confirm in `services/kyc` that no "move to review" route or status exists, then correct the row to not carried
- [ ] T059 [P] `CLAUDE.md`: add spec 034's row to the table and, under *Working here*, three sentences: a service route names its callers (`Routes.serviceOf`, the scan); the caller's address is `contract.http.CallerAddress`; a real-money brand is refused on an installation marked for tests or with an unsigned provider and no source addresses. `tests/original/README.md`: the list of recordings to retake at `3eac7e33a`
- [ ] T060 Run quickstart §1 to §4 in order; `just features` (0 findings), `just test`, every `just service <name> test` named there, `just player-sdk-test`, `just backoffice-test`. Fix what fails
- [ ] T061 File the two issues research.md's *Follow-ups* names (ankka: a command after `thenEnd`; ankka-vendor: module-declared readiness conditions) only if the person says to in the pull request; otherwise list them in the pull request's description with quickstart §5's three installation steps as what remains before real money

## Dependencies

- Phase 2 blocks everything: T005 before T019, T052, T053; T007 and T009 before any ACL task.
- US1's three groups are independent of each other (merchant; psp-gateway with T021; wallet with responsible gambling and the backoffice). T015 waits for T014 and T027. T019 needs T005.
- US2: T031 before T036 is applied anywhere (R8); T033 needs T032; T038 needs T037; T040 needs T039.
- US3 is independent. US4: T045 to T049 in any order after T007; T050 last. T040's two routes are named in T046's file: do T040 first or in the same change.
- US5 needs T005; T054 needs T052. US6 is independent (T003 first).
- T060 after every story.

## Parallel examples

After Phase 2, six agents can take: merchant (T010 to T016), psp-gateway and the tool (T017 to T021), wallet and responsible gambling (T022 to T029), rewards (T030 to T034), game-provider with the simulator and US3 (T035 to T043), and the realm with the tool's US5 part (T055 to T057). US4's ACL tasks touch files the others edit (`players` `Endpoints.scala`, wallet `ServiceEndpoint.scala`, game-provider `Endpoints.scala`), so they follow, in parallel among themselves (T046 to T049), with T050 last.

## Implementation strategy

The contract first. Then the money paths, in the order a brand would be hurt: US1's merchant group and US2's rewards group. US4 after the stories that add routes, so each new route is named once. Each story ends at a checkpoint that passes on its own; the branch is one pull request, since `Routes.service` cannot be deleted until every service has stopped using it.

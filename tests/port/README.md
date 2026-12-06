# Recordings of the original

What the rebuilt services' parity tests replay (spec 001 FR-029 to FR-032). Made by
`tests/original/README.md`'s method; each file names the requirement it establishes.

## attribution (spec 012, T006)

Recorded 2026-10-28 from the original at `a78decf1`, on its own KinD stack with the affiliate service
installed, twice, on fresh ids: twelve recordings, the suite's four affiliate scenarios and eight by
`tests/original/attribution-driver/`, each `pass` on both runs. `attribution/README.md` says how they were
made and how `ParitySuite` translates them
(`services/attribution/src/test/scala/io/eitheror/casino/attribution/port/Translate.scala`).

## programme (spec 013, T006)

Not recorded yet. `programme/README.md` says what the directory will hold: thirteen recordings by
`tests/original/programme-driver/`, one per driver scenario of
`specs/013-affiliate-programme/contracts/recording.md`, how they are made, and the marked divergences.

## support-agent (spec 017, T055)

Recorded 2026-11-11 from the original at `7630feb0`, twice, on fresh players. The original's agent
ran on the host against its kind stack, with PydanticAI's `FunctionModel` scripted in place of
Anthropic, by `tests/original/support-agent-recorder.py`. There are 19 recordings: the six read
tools, a text reply, each write tool's approve and reject, the routes around a pending decision, and
the refused tokens. `support-agent/README.md` says how they were made and what they show about the
original.

## engagement (spec 014, T051)

Recorded 2026-11-08 from the original at `7630feb0`, twice on fresh ids. The run used its kind stack
with `e2e-recording.patch`, `e2e-rg-kyc.patch` and `e2e-crm.patch`. Customer.io was answered by
`crm-stub` on the host, and spinvibe's CRM configuration was seeded at the stub before each group,
with a transactional id for every trigger. The payment providers were answered by `psp-stub`, after
psp-gateway was repointed from the sandboxes. `tests/original/README.md` *Recording the engagement*
says how. 73 recordings, each with the CRM calls its players caused in `outbound` (`crm-track`,
`crm-app`):

| Recordings | Requirement |
|---|---|
| 53 of the suite: `TestScenario16_*` (2), `TestScenario21_CleanGrantEveryPath` and `_SuspectedDuplicate_RefusedOnEveryPath`, `TestScenarioFreeSpinsPlay_CustomerIOGrant`, and the RG and KYC scenarios 26–28 | 014/FR-006 (the events and their identifies) |
| 20 of `tests/original/engagement-driver/`, named as the feature scenarios they record | as each names |

Not kept:
- `TestScenarioFreeSpinsPlay_StacksOnActiveBonus`: its two runs differed in step count three times
  over, a poll the merge cannot collapse. It is replayed from `tests/port/rewards/` (research R2).
- `TestScenario27_RGBreaks_OperatorLiftsBreak` and `TestScenario27_RGPlay_SignInSelfExcludedRefused`:
  they fail on the original itself, in both runs, at the scenario 26 helper's RG answer.

Five scenarios differed in step count between the first two runs; they were recorded twice more and
that pair kept.

What the original answers where the features say otherwise:
- **Operators on push-gateway.** An operator's token is refused 401 `unauthenticated`, by
  `/v1/presence` and by `/v1/stream`. push-gateway trusts only `casino-spinvibe`, as the chart
  ships it. So `subject_unresolved` and an operator's presence are not shown.
- **The deposit day's reset** sends the player who deposited two identifies with
  `daily_deposit_count` 0, where the feature says one.
- **A CRM send's inbox item** has no class. It is the item whose `originName` is `Customer.io campaign`.

## game-provider (spec 003, T015)

Recorded 2026-10-10 from the original at `21da61f0`, run on its own KinD stack (`just dev-kind`,
`just kind-install-wallet`, `just kind-install-casino`, ST8 answered by `fake-st8`), twice, on fresh ids.

| Recordings | Requirement |
|---|---|
| 29 `TestScenario15_St8Wallet_*` | FR-003, FR-005, FR-011 to FR-017 |
| 4 `TestScenarioFreeSpinsPlay_*` | FR-013, FR-025 |

How they were made, where it differs from the README's compose steps:

- The KinD stack, not compose: the original's local defaults for the suite (`just test-st8`) are its KinD
  ports, and its compose file has no substrate. The suite's URLs: substrate `localhost:18080` and its
  internal API `localhost:19001` (port-forwards), the rest the cluster's node ports.
- The free-spins scenarios run first, on a freshly restarted `fake-st8`: the ST8 suite registers its own
  key with the adapter and its teardown resets the adapter to its configured key, not `fake-st8`'s, after
  which `fake-st8` cannot bind a wallet token.
- The free-spins scenarios log in as the cluster's `dev-operator` (`deploy/kind/values-dev.yaml`); its
  password on the fresh cluster did not match the documented one and was reset to it.
- Consecutive reads of the same path are collapsed to the last (`merge.Collapse`): the free-spins
  scenarios poll a grant until it settles, a different number of times each run.
- `TestMain`'s calls (the suite's health checks and its key reset) are not a scenario and are not kept.

The free-spins scenarios' callbacks go from `fake-st8` to the adapter inside the cluster, so the recorder
does not see them: what is recorded is the launch, `fake-st8`'s `/test/free-spin`, and the outcome read
from the wallet and the grant, much of it other services' (`players`, `rewards`, `wallet`).

The parity suite (`services/game-provider`, `ParitySuite`) replays all 33 green. How it stands in for what
is not the service is in its doc comment: control steps as kit setup, other services' steps as recorded,
`fake-st8`'s steps as the callbacks it makes, the player's starting balance from the first money answer
(the suite shares one player across its tests), and a callback the original refused `auth_failed` signed
with another key, since the recorder keeps no signature header.

### Not recorded

- `TestScenario7_CasinoGate3_*` (4): they fail on the original itself at `21da61f0`. Three call the
  substrate's `/internal/actions/execute` with `VerifyPlayer`, `PlaceBet` and `CloseSession`, which the
  catalogue answers `NO_HANDLER` or with `TL0300` where the test expects `INSUFFICIENT_FUNDS`;
  `RGEnforcement` skips itself. A recording of a failing test is not the original's behaviour.
- The Playwright launch and catalogue reads: the recorder is the Go suite's transport, and the
  Playwright suite is spec 001 FR-033's check against a rebuilt brand, not a recording.

## ingest (spec 006, T005)

Three of merchant's recordings, copied unchanged: `TestScenario12_OnboardingGate3_FullChain`,
`TestScenario13_DreamzPay_FullChain` and `TestScenario14_CasinoDeposit_PlayerToWallet`, whose public cashier
steps are `ingest`'s. The key the replay sends is the one the key-generation step answered. `ingest/README.md`
says which steps are the service's and which are `FakeMerchant`'s.

## ingest (spec 006, T026)

Recorded 2026-10-24 from the original at `659c2d6b`, twice, on fresh ids: 25 recordings by
`tests/original/ingest-driver/`, one per scenario of `features/payments/cashier.feature` the original can
show. Run natively (substrate, merchant-service and psp-gateway from the `659c2d6b` worktree), not on the
KinD stack; `ingest/README.md` says how, what the original answered and which answers are marked
divergences.

## merchant (spec 004, T019)

Recorded 2026-10-18 from the original at `659c2d6b`, run on its own KinD stack, twice, on fresh ids:
22 recordings, every one `pass` on both runs. What they establish is `specs/004-merchant/contracts/recording.md`.

| Recordings | Made by | Requirement |
|---|---|---|
| `TestScenario12_OnboardingGate2_ServicesHealthy`, `TestScenario12_OnboardingGate3_FullChain` | the Go suite with `e2e-merchant.patch` | 004/SC-001 (US4, US6, US1) |
| `TestScenario13_DreamzPay_FullChain` | the Go suite with `e2e-merchant.patch` | 004/FR-013 (US1 with a real adapter) |
| `TestScenario14_CasinoDeposit_PlayerToWallet` | the Go suite with `e2e-merchant.patch` | 004/FR-021 (US1 scenario 3, the credit) |
| 18, one per scenario of `features/payments/deposits.feature` and the second-submit cashier scenario | `tests/original/merchant-driver/` | 004/FR-015 to FR-026, each file naming its own |

How they were made, where it differs from the README's compose steps:

- The KinD stack, not compose, for all of them (as game-provider's): it is the one stack with
  substrate, merchant-service, psp-gateway, Keycloak, casino-service and the wallet together. The
  suite's URLs: substrate `localhost:9000` and its internal API `localhost:19001` (port-forwards),
  merchant-service `localhost:8086`, the gateway `localhost:8087`, Keycloak `localhost:8180`, the
  casino backoffice `localhost:8083` (node ports). The driver ran with `-merchant-url
  http://localhost:8086 -substrate-url http://localhost:9000` and the cluster's
  `MERCHANT_SERVICE_INTERNAL_SECRET`.
- The cluster's images predated `927a80d1` (merchant-service's capture durability, substrate's
  projection routes), so substrate and merchant-service were rebuilt at `659c2d6b`
  (`deploy/kind/build-and-load.sh --force`). psp-gateway's image (2026-10-14) has no change since;
  wallet-service's predates spec 253's pool changes, which the recordings read only as the balance a
  replay takes from the fake wallet.
- psp-gateway in the cluster pointed at the providers' real sandboxes and an ngrok URL. Before
  recording, every provider base URL was set to `http://127.0.0.1:9` (nothing answers), DreamzPay's
  to the stub's `http://localhost:18103` (the player's browser's, never called by the suite), and
  `PSP_GATEWAY_BASE_URL` to `http://psp-gateway:8087`. Nothing left the machine.
- The cluster's `PAYMENT_EXPIRY_MINUTES` is 5 (the original's default is 30); the driver's
  deadline scenarios use the sweep with `olderThanMinutes=0`, so no recording depends on it.
- The two sweep recordings were re-recorded on 2026-10-18 with `Listed`: the first run swept before
  substrate's namespace listing showed the payment, so the sweep missed it (`tests/original/README.md`).
- The suite's recordings begin at Keycloak, so the recorder filed them under `realm/` and
  `substrate/`; they are kept here with `service: merchant`, each step keeping its own service.
  `merge` writes `_suite/suite-result.json` for its own run only, so its results were added to the
  existing file, not written over it.
- The merchant keys in the answers are the local cluster's, minted per run for that run's sub-brand;
  the DreamzPay keys are the stub's published test values.

What the recording run found about the original, each a finding in spec 004's *Recordings*, none a
requirement:

- **A DreamzPay terminal made through `psp-credentials` cannot take a deposit.** Since `2add2353`
  (2026-08-03) the gateway reads a real provider's credentials only from the terminal it is sent
  (`hpp.go`, `rejectMissingCredentials`). The cashier's submit matches a `psp-credential` by name
  first and sends it with no properties, so the submit answers `500 psp_error_502`. Scenarios 12 to
  14 onboarded that way and have failed since August (CI skips them: no `DREAMZPAY_*`, and Gate3 was
  skipped). `e2e-merchant.patch` now registers the terminal as the original's backoffice does,
  `POST /v1/merchants/{id}/gateways/DREAMZPAY/integrations` with the credentials as its properties,
  then `…/integrations/{id}/activate`, and routes to its id.
- **Two stale assertions**, corrected in the patch: the relay page's field is `memberId` since
  `8361fa09` (2026-06-05), not `MemberID`; the wallet twin's `real_balance` is in minor units (€10 reads
  `1000`), not major.
- **A new casino player's login is refused `401 email_not_verified`** until Keycloak's `VERIFY_EMAIL`
  is cleared; scenario 14 now clears it as scenario 16 does (`s16ClearEmailVerification`).
- merchant-service answered its first operator request after a restart `401`, and the same token
  `200` a minute later: the realm's keys are fetched lazily. Not a behaviour to keep; noted because a
  first run straight after a deploy fails on it.
- **The expiry sweep does not see a payment made moments before it.** It lists payments through
  substrate's namespace listing, which lags the twin write, so a fresh payment past its deadline
  waits for the next sweep. Harmless at the CronJob's cadence; it made the first deadline
  recordings show an unexpired payment while the driver, checking only codes, passed.

The driver needed two fixes against the running original, neither changing what it asks:
the credential twin it gives a webhook secret is named as the original's `twinUrl` names a non-UUID
id (`nameUUIDFromBytes("merchant." + id)`; substrate takes only UUIDs), and substrate's twin `POST`
always answers `201`, which the setup steps now expect.

## psp-gateway (spec 005, T026)

Recorded 2026-10-20 from the original at `01371a54` (the gateway's image built 2026-10-14, after its last
change, `71a5298b`), on its own KinD stack, twice, on fresh ids: 140 recordings by
`tests/original/gateway-driver/`, one per scenario of `features/payments/{providers,crypto,withdrawal-payments,outcomes}.feature`
per provider, 120 `pass` and 20 `fail` on both runs alike. `services/psp-gateway`'s `ParitySuite` replays
all 140; how it stands in for what is not the service, and the divergences it names (each checked still to
differ), are in `port/Parity.scala`. The replayer leaves `observe:` steps alone, so the suite compares two of
them itself: the provider calls by number, method and path, and the outcomes the receiver was told by
session, verb and the answer it had. `CoverageSuite` checks a deposit per provider and a payout per payout
provider, each on two runs.

The first replay found one gap in the port, since fixed: BounceMoney's webhook checked the reference
against the session but not the amount or currency, so a signed event for 500.00 captured a 50.00
deposit (FR-013).

How they were made, where it differs from the README's steps:

- `psp-stub` (`stubs/bin/psp-stub`, `PSP_STUB_GATEWAY_URL=http://localhost:8087`) and the receiver (`:18110`)
  ran on the host. The gateway's deployment was pointed at them with `kubectl --context kind-eitheror-dev`:
  every provider's base URL at `http://host.docker.internal:1810x` (DreamzPay at `http://localhost:18103`,
  the browser's), `T365_BASE_URL` added (the deployment had none, so T365 went to `https://api.t365.io`),
  ConnecX at `http://127.0.0.1:9`, `PSP_GATEWAY_BASE_URL` `http://localhost:8087` (it was an ngrok
  address), and merchant-service and casino-service at the receiver. The preflight found every outside
  system stubbed. Afterwards the two service addresses were put back; the providers were left at the
  stub and the base URL local, since the real sandboxes and the ngrok address are not this run's to
  reopen.
- The driver needed four fixes against the running original, none changing what it asks: the re-drive
  of an outcome whose attempts timed out now waits for the last attempt to time out (the original writes
  its undelivered marker only then, so the re-drive found nothing); a webhook psp-stub sends is checked
  by the gateway's status in the stub's answer; a run's ids are templated in a body's strings only (a
  captured coin amount stands as a number in Cozeni's request, and a placeholder there was not JSON, so
  the encoder failed and every Cozeni deposit recording was written empty); and an encoding error now
  fails the scenario rather than writing an empty file. `merge` had the same two faults (a varying value
  replaced in a number, a forged webhook's `created`; its encoding error ignored) and wrote
  `_suite/suite-result.json` in place of the suites' results already there; all three are fixed, each
  with a test.

What the recording found about the original, each a `fail` in `psp-gateway/suite-result.json`, none a
requirement until its spec says so:

| Scenario | The original | The feature |
|---|---|---|
| a deposit for a sub-brand with no credential (all nine) | `502 no <PSP> credentials configured for this merchant`; nothing called | refused naming both (`404`) |
| a webhook whose signature does not verify: Cozeni, EuPaymentz, T365, Unity Finance | `200` | `400`, the decision of 2026-10-19 (DreamzPay, BounceMoney and Digitarium answer `400` already) |
| a webhook for an unknown reference: BounceMoney, Digitarium | `502 session lookup failed` | acknowledged |
| a crypto deposit: Morphosis | no `validUntil` | a deadline |
| a confirmation with an unreadable received amount: Morphosis | nothing settles (the missing amount is failed `underpaid`) | treated as short |
| a payout repeated under its request id, and a duplicate reference: Unity Finance | `409 {"status":"ALREADY_INITIATED"}` | the first answer; `already_initiated` |
| a payout with an empty credential: Unity Finance | `400 {"error":"missing_credentials","status":"REJECTED"}` | a credential failure |

## players (spec 008, T029)

Recorded 2026-10-26 from the original at `a78decf1`, on its own KinD stack, twice, on fresh ids: 57
recordings by `tests/original/players-driver/`, one per scenario of `features/players/*.feature` the
original can show (48 `pass` and 9 `fail` on both runs), and the original's three
`TestScenario18_MultiAccountDetection_*` tests (`pass`). `players/README.md` says how they were made,
where that differs from `tests/original/README.md`, and why each of the nine differs.

## rewards (spec 011, T066)

Recorded 2026-11-02 from the original at `7630feb0` (with #730), on its own KinD stack, twice, on fresh
ids: 47 recordings, every one `pass` on both runs. 25 from the Go suite (scenarios 16, 18, 19, 21, 244,
245 and 254, the bonus bust and five free-spins plays) and 22 by `tests/original/rewards-driver/`.
`TestScenario23_RewardGrantExpiry` fails on the original itself and
`TestScenario21_CodeMinDepositDepositNumberWindow` did not repeat; neither is kept. `rewards/README.md`
says which requirement each establishes, how the run differed from `tests/original/README.md`, and why.

## payouts (spec 007, T053)

Recorded 2026-10-31 from the original on its own KinD stack (casino-service at `e7d8f2de`, with the
brand's withdrawal limits; the rest at `a78decf1`), twice, on fresh ids: 56 recordings by
`tests/original/payouts-driver/`, one per scenario of `features/payouts/*.feature` the original can
show, and the original's four `TestScenario251_*` tests, every one `pass` on both runs.
`payouts/README.md` says how they were made, what the run found about the original, and how the
terminal listings are read.

## audit (spec 018, T056)

Nothing recorded: every row is translated, 2026-11-09. The original's audit query is internal and
unauthenticated and nothing in a brand calls it; its tests are the CLI's over a stub (rows 2–5),
the in-memory pseudonym registry's (row 6), and one assertion of end-to-end scenario 2 (row 1), which
would need the original's whole stack started over the kind installation. `audit/README.md` says
where each row comes from and how `services/audit/.../port/ParitySuite.scala` holds it; `just
audit-parity` runs them.

## The description check (spec 031)

Nine services keep a description of their player routes, `services/<service>/openapi.player.json`.
Each one's `port/DescriptionSuite` replays every recording here against it, through the
`contract.port.DescriptionCheck`: a recorded call to one of its player routes must answer a status
the description names, or one of the platform's own, with a body its schema admits. The routes no
recording calls are listed, per service, in `unrecorded-player-routes/` (its `README.md`).

## To retake at 3eac7e33a

Recordings the original changed under after they were taken (spec 034). Each one's parity test names
it as a divergence, "spec 034: retaken at the new pin", until it is recorded again from the original at
`3eac7e33a` or later.

- psp-gateway, Gigadat (`<scenario>/gigadat.json`; d31dcc46d: Gigadat names the reference
  `?transaction=`, and the webhook is refused `403 forbidden` from outside `GIGADAT_WEBHOOK_SOURCE_IPS`;
  retake with the reference as `transaction`, and add a recording from outside the list):
  - a provider's webhook reporting the withdrawal's outcome tells the brand once with the provider's reference (completed)
  - a provider's webhook reporting the withdrawal's outcome tells the brand once with the provider's reference (failed)
  - a verified webhook reporting success tells the cashier the payment is captured, once, and the provider session records it delivered
  - a webhook for a reference the gateway does not know is acknowledged and moves nothing
  - a webhook reporting a failure tells the cashier the payment failed with the provider's code and a reason a player can read
  - a webhook reporting a status that is not final leaves the provider session open and the cashier untold
  - a webhook whose signature does not verify is refused as a bad request, logged, and moves nothing
  - the same webhook arriving again for a captured provider session is acknowledged and the cashier is not told twice
- merchant (`merchant/`; e192ef5c6, #817: an abandon only stamps `abandonedAt` and leaves the payment
  open, its read answering `abandonedAt`; a capture after a failure or an expiry captures it and
  answers the failure as `superseded*`; retake the abandon and its read, and add a capture after an
  abandon, after a failure and after an expiry):
  - a player abandoning the session with its cashier ticket fails the payment as abandoned and reaches the brand
- rewards (`rewards/`; b8b9491b4, #810: the original reads ST8's `finished` as a status of its own and
  finalises partly played free rounds five minutes after it; nothing under `tests/port/rewards/` records
  it yet, so these are new recordings, not retakes; the drivers' `NotDriven` names each until then):
  - free rounds partly played that the game provider has reported finished for five minutes are paid in full and completed before their expiry
  - free rounds the game provider reported finished less than five minutes ago stay live
  - free rounds the game provider reports finished stay live and are not cancelled
  - free rounds nothing was played on are not asked about at the game provider and expire unused

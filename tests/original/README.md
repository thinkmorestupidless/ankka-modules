# Recording the original

How `tests/port/` is made (spec 001 FR-029 to FR-032; `specs/001-brands-and-projects/contracts/recording.md`).
Run only against a local original, never a shared or production one. Nothing here is applied to the
original's repository except in your own local checkout, and nothing is pushed there.

## What is here

| Path | What it is |
|---|---|
| `compose.override.yml` | `psp-stub` (the nine payment-provider stubs) beside the original's stack, and the gateway pointed at it; `crm-stub` (Customer.io's two hosts) and casino-service pointed at it |
| `e2e-crm.patch` | lets the original's two Customer.io clients (casino-service's `CustomerIOClient`, the TL runtime's `customerio_dispatch`) take their hosts from `CUSTOMERIO_TRACK_URL` / `CUSTOMERIO_APP_URL`, which the original hard-codes; see *Recording the engagement* |
| `e2e-recording.patch` | adds `record_test.go` to the original's `tests/e2e`: with `EITHEROR_RECORD_TO` set, every request a test makes is recorded, and any to a host off this machine is refused |
| `e2e-rg-kyc.patch` | the responsible-gambling and KYC scenarios the original's suite lacks (FR-030); see `e2e-rg-kyc.md` |
| `e2e-merchant.patch` | unskips `TestScenario12_OnboardingGate3_FullChain`; corrects scenario 12's and 13's routing-rules calls to the route as served (spec 004 research R6); registers scenarios 12 to 14's DreamzPay terminal as a gateway integration carrying its credentials, as the original has needed since `2add2353`; clears a new casino player's `VERIFY_EMAIL` in scenario 14; and corrects two stale assertions (`memberId`, the wallet's minor units). See `tests/port/README.md` |
| `merchant-driver/` | drives the original's `merchant-service` cashier for the behaviours the suite never reaches (spec 004); see *Recording the cashier directly* |
| `ingest-driver/` | drives the original's cashier edge, the routes spec 006's `ingest` takes over, for what the suite never sends; see *Recording the cashier edge* |
| `players-driver/` | drives the original's `casino-service` player, session and backoffice routes and its Keycloak for what spec 008's `players` takes over; see *Recording the players* |
| `payouts-driver/` | drives the original's `casino-service` withdrawal routes (the request, the terminals, the destinations, the queue, the decisions and the internal outcome route) for what spec 007's `payouts` takes over (scenario 30); see *Recording the payouts* |
| `rewards-driver/` | drives the original's `casino-service` reward routes (the #730 gates, the operator's awards with no offer, the revoke of free rounds, the preview, the reorder, the delete and the reward lists) for the scenarios of spec 011's features its suite does not reach; see *Recording the rewards* |
| `engagement-driver/` | drives the original's CRM configuration, Customer.io webhook, daily reset, agent-stream and player-stream routes and presence for the scenarios of spec 014's features its suite does not reach; see *Recording the engagement* |
| `crm-seed/` | points the recording brand's CRM configuration at crm-stub, a transactional id for every trigger, and puts the found one back after the run |
| `crm-captures/` | after a run, gives each recording the calls crm-stub received for its players (`outbound`, contracts/recording.md) |
| `reporting-driver/` | seeds a player through the original's own routes, then drives `casino-service`'s reports, dashboard and dispute report (with their refusals and the Reports flag off) for what spec 015's `reporting` takes over; see *Recording the reports* |
| `gateway-driver/` | drives the original's `psp-gateway` against `psp-stub`, with a receiver standing in for merchant-service and casino-service (spec 005); see *Recording the gateway directly* |
| `recorder/` | the transport `record_test.go` installs |
| `merge/` | turns two runs into the committed recordings: `vary`, captures, `suite-result.json`; collapses a poll's repeated reads to the last, and redacts passwords and tokens from bodies and `X-Internal-Secret` from headers |
| `preflight/` | refuses to start while any outside system the original calls has no stub answering: psp-stub's nine ports, the game provider and, given `-receiver`, the gateway driver's receiver; given `-cashier`, also that the original's cashier route answers; given `-crm`, crm-stub on both hosts |

## Recordings to retake at 3eac7e33a

Spec 034 changed what some recordings show (Gigadat's webhook reference and source addresses; a
merchant deposit's abandon and a capture superseding a failure or expiry). Until they are recorded again
from the original at `3eac7e33a` or later, each one's parity test names it as a divergence. The list,
by service and scenario, is in `tests/port/README.md`, *To retake at 3eac7e33a*.

## Steps

The two repositories are checked out side by side (`~/Documents/projects/eitheror/{eitheror-platform,ankka-casino}`).

```bash
cd ../eitheror-platform                                   # your local checkout of the original
git switch -c local/recording                             # never pushed
git apply ../ankka-casino/tests/original/e2e-recording.patch ../ankka-casino/tests/original/e2e-rg-kyc.patch \
  ../ankka-casino/tests/original/e2e-merchant.patch
docker compose -f dev/compose/full-stack.yml -f ../ankka-casino/tests/original/compose.override.yml up -d
just dev-substrate & just dev-wallet-service & …         # the original's native services, as its README says
(cd tests/fake-st8 && go run .) &                         # the payment providers are psp-stub, in the compose override

cd ../ankka-casino/tests && go run ./original/preflight -original ../../eitheror-platform   # must say every system is stubbed

cd ../../eitheror-platform/tests/e2e
for run in 1 2; do
  EITHEROR_SUBSTRATE_URL=http://localhost:9000 EITHEROR_RECORD_TO=/tmp/recording-$run \
  EITHEROR_ORIGINAL_COMMIT=$(git rev-parse --short HEAD) \
    go test -tags e2e -count=1 -json ./... > /tmp/recording-$run.json
done

cd ../../../ankka-casino/tests
go run ./original/merge -run1 /tmp/recording-1 -run2 /tmp/recording-2 \
  -results1 /tmp/recording-1.json -results2 /tmp/recording-2.json -out port
cd .. && just modules recordings check
```

For the casino scenarios the original's KinD stack is the one that runs (`just dev-kind`,
`just kind-install-wallet`, `just kind-install-casino`): its compose file has no substrate.
`tests/port/README.md` records how spec 003's recordings were made on it.

Each run uses fresh ids because the suite mints them per run. A recording that did not repeat step for
step keeps `runs: 1`, and `recordings check` refuses it until the scenario is made repeatable.

## Recording the wallet directly

The suite reaches the wallet only through casino-service and the ST8 adapter, so its recordings
are those services'. `wallet-driver/` drives the original's `wallet-service` itself (spec 002
research R13): one scenario per scenario of `features/wallet/*.feature`, each named exactly as the
feature names it, plus the ST8 wallet shapes and `TestScenario22`'s resolver shapes.

- It calls the `/internal/v1/wallet/{brand}/{player}/{currency}/...` routes, the same handlers as
  the player-token `/v1/wallet/...` routes, signed as casino-service signs them:
  `X-Internal-Brand-Id: <brand>` and `X-Internal-Secret: hex(HMAC-SHA256(WALLET_INTERNAL_SECRET, brand))`.
  The secret is never recorded.
- Each scenario takes a fresh player and creates its player and wallet twins on substrate as
  casino-service does at registration (the original's deposit refuses `WALLET_NOT_FOUND`
  without them). Those calls are `setup:` steps; reads of the wallet twin the original has no
  route for (deposit turnover pending) are `observe:` steps. A replay skips both kinds.
- Requests carry placeholders, never a run's values: `{brand}`, `{player}`, `{walletTwin}`, an id
  the scenario minted (`{r1}`, `{p1}`, `{session}`, a grant's UUID by its award's name) and an id
  the original minted, captured from the answer that gave it (`{w1}` from `$.requestId`). The
  parity harness mints the first kinds and fills captures from the rebuild's answers.
- Amounts go in as the original takes them: major-unit decimal strings on deposit, bet, win,
  award and create-withdrawal-request; cents as numbers on the withdrawal lifecycle routes.

```bash
just dev-wallet-service                     # in the original: wallet-service on :8081, substrate on :8080
cd tests
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/wallet-$run EITHEROR_ORIGINAL_COMMIT=$(git -C ../../eitheror-platform rev-parse --short HEAD) \
    go test -tags e2e -count=1 -json ./original/wallet-driver/... \
      -args -wallet-url http://localhost:8081 -substrate-url http://localhost:8080 -brand spinvibe > /tmp/wallet-$run.json
done
go run ./original/merge -run1 /tmp/wallet-1 -run2 /tmp/wallet-2 -results1 /tmp/wallet-1.json -results2 /tmp/wallet-2.json -out port
```

A scenario whose answer differs from what its feature expects fails in the run's result and is
still recorded: the recording is the original's behaviour, and the failure is a finding for the
spec. `go test ./original/wallet-driver/...` without the tag checks the driver against a stub.

## Recording the cashier directly

The suite reaches merchant-service's cashier only on its happy path (scenarios 12 to 14), so the
failure, expiry, abandon, signature and variance behaviours would rest on its unit suites, which mock
the substrate. `merchant-driver/` drives the cashier itself (spec 004 research R6): one scenario per
scenario of `features/payments/deposits.feature` and the cashier scenario spec 004 owns, each named
exactly as the feature names it.

- Each scenario seeds a fresh brand through the original's `DevSeedRoutes`
  (`/internal/v1/seed/hierarchy/{brand}`, then `/internal/v1/seed/merchants/{brand}`: a merchant key,
  a catch-all tree to `SIM` and the `SIMULATOR` credential the gateway's stub serves). No Keycloak
  token is needed. These are `setup:` steps a replay skips.
- The capture, fail, abandon and sweep routes take `X-Internal-Secret`
  (`MERCHANT_SERVICE_INTERNAL_SECRET`, `changeme` in dev; on the kind cluster it is in the
  `merchant-service-config` config map, read with the kind-only kubeconfig); it is never recorded. The replay sends
  those steps as `psp-gateway`'s identity.
- A webhook secret on the credential and the gateway's undelivered marker are written to substrate
  as merchant-service and psp-gateway write them (`eitheror-psp-credential`, `psp-checkout-session`).
- The deadline is the original's sweep with `olderThanMinutes=0`, named `time: …`. The sweep lists
  payments through substrate's namespace listing, which lags its writes: a sweep sent straight after
  the submit missed the payment and recorded it unexpired (found 2026-10-18). `Listed` waits for the
  listing, filtered to the sub-brand, as an `observe:` step (only the answer that held is recorded),
  and the read after the sweep is checked for its status (`WantField`), not only its code. The replay
  makes a sweeping recording's payments under a 3-second deadline and waits for it. "A signed capture arriving while the secret cannot be read" is not driven: it
  needs the substrate down mid-request, and `CashierCaptureAuthSpec`'s case is ported instead.

```bash
cd tests
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/merchant-$run EITHEROR_ORIGINAL_COMMIT=$(git -C ../../eitheror-platform rev-parse --short HEAD) \
    go test -tags e2e -count=1 -json ./original/merchant-driver/... \
      -args -merchant-url http://localhost:8085 -substrate-url http://localhost:8080 > /tmp/merchant-$run.json
done
go run ./original/merge -run1 /tmp/merchant-1 -run2 /tmp/merchant-2 -results1 /tmp/merchant-1.json -results2 /tmp/merchant-2.json -out port
```

## Recording the cashier edge

`ingest-driver/` drives merchant-service's public cashier routes as a sub-brand's server would (spec 006;
`specs/006-ingest/contracts/recording.md`): one scenario per scenario and outline example of
`features/payments/cashier.feature` the original can show, named as the feature names it with the example
in brackets, and the header-case edge case. `NotDriven` says why the rest are not; `go test` checks every
name against the feature.

- It reuses merchant-driver's `Session` with `Service: "ingest"`, so recordings land under `ingest/`. Each
  scenario seeds its own sub-brand (and a second one where it needs another sub-brand's key) through the
  seed routes; the raw key is captured from the seed's answer.
- The key header is recorded as sent: `{merchantKey}` for the seeded key, `{otherMerchantKey}` for the
  second sub-brand's, empty when none was sent (`NoKey`), the literal made-up key otherwise. Extra headers
  go on the wire spelt as given, so `MerchantKey` is sent as `MerchantKey`.
- What the original has no route for is written to substrate as merchant-service writes it: a key
  disabled (the `eitheror-merchant-keys` twin with `active: false`), a tree with no deployed version or one
  that matches nothing (`eitheror-merchant-routing`). The key's hash, id and creation time are templated.

On 2026-10-24 the original's KinD cluster was gone and the disk had no room to rebuild it, so the run used
the original natively: Postgres, Neo4j and NATS in Docker; substrate, merchant-service and psp-gateway from a
worktree at the pinned commit (`tests/port/ingest/README.md` has every setting).

```bash
cd tests
go run ./original/preflight -original <the original's checkout> -cashier http://localhost:8085
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/ingest-$run EITHEROR_ORIGINAL_COMMIT=$(git -C <the original's checkout> rev-parse --short HEAD) \
    go test -tags e2e -count=1 -json ./original/ingest-driver/... -run TestCashier \
      -args -merchant-url http://localhost:8085 -substrate-url http://localhost:8080 > /tmp/ingest-$run.json
done
go run ./original/merge -run1 /tmp/ingest-1 -run2 /tmp/ingest-2 -results1 /tmp/ingest-1.json -results2 /tmp/ingest-2.json -out port
```

## Recording the gateway directly

The suite reaches psp-gateway only through DreamzPay (scenarios 13 and 14, already recorded under
`tests/port/merchant/`), so the other providers, the payouts and the outcome rules would rest on its
unit suites, which mock the providers. `gateway-driver/` drives the gateway itself (spec 005 research
R16; `specs/005-psp-gateway/contracts/recording.md`): one scenario per scenario of
`features/payments/{providers,crypto,withdrawal-payments,outcomes}.feature`, per provider where the
feature is per provider, each named exactly as the feature names it with the provider as a suffix
(`…/cozeni`) and an outline's example in brackets. `scenarios.go` lists them; `go test` checks every
name against the features and says which feature scenario is not driven and why.

- **psp-stub is every provider.** Each scenario sets its provider's control to `pending` first, so no
  webhook reaches the gateway before the scenario asks psp-stub for one (`POST /__webhook`); the step's
  answer is the gateway's. A webhook the stub cannot make (a bad signature, a tampered amount, an
  unknown reference, a crypto amount missing or unreadable) the driver writes itself, signed with the
  stub's key or another, named `webhook (forged): …`. DreamzPay is reached by the player's browser, so the
  driver plays it: the gateway's relay page, then its form posted to the stub.
- **The receiver** (`gateway-driver/receiver`) stands in for merchant-service and casino-service:
  point the gateway's `PSP_GATEWAY_MERCHANT_SERVICE_URL` and `CASINO_SERVICE_URL` at it. It serves the
  terminal properties the gateway reads when a webhook arrives (each scenario's terminal carries the
  stub's credentials, as `terminalProperties` on the initiation does), logs every outcome call (path,
  body, headers without `X-Internal-Secret`), and answers as the scenario scripts: `200`, `503`, `400`,
  or nothing.
- **Steps.** psp-stub's `/__control` and the receiver's arrangement are `setup:`; psp-stub's
  `/__received` (the provider call) and the receiver's log (the outcome call) are `observe:`, cut to
  what the scenario caused, with form bodies as their fields, ids templated (`{payment}`,
  `{reference}`, `{request}`) and timestamps, salts, tokens and signatures marked `vary`; the re-drive
  (`POST /internal/v1/psp/redrive-undelivered`, the secret never recorded) is `time: …`. Credentials
  in a body or a header are recorded as `<redacted>`.
- **Settings the gateway needs** beyond the compose override's base URLs: `PSP_GATEWAY_BASE_URL` its
  own address as psp-stub reaches it (`PSP_STUB_GATEWAY_URL` on psp-stub likewise), and
  `MERCHANT_SERVICE_INTERNAL_SECRET` known to the driver (`-secret`). On the kind stack the receiver's
  address is the host's on the kind network (`172.18.0.1` on Linux, `host.docker.internal` on macOS).

```bash
cd tests
go run ./original/gateway-driver/receiver -addr :18110 &          # both runs share it
go run ./original/preflight -original ../../eitheror-platform -receiver http://localhost:18110/healthz
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/gateway-$run EITHEROR_ORIGINAL_COMMIT=$(git -C ../../eitheror-platform rev-parse --short HEAD) \
    go test -tags e2e -count=1 -timeout 60m -json ./original/gateway-driver/... \
      -args -gateway-url http://localhost:8087 -receiver-url http://host.docker.internal:18110 > /tmp/gateway-$run.json
done
go run ./original/merge -run1 /tmp/gateway-1 -run2 /tmp/gateway-2 -results1 /tmp/gateway-1.json -results2 /tmp/gateway-2.json -out port
```

The outcome scenarios wait out the original's budgets (10 seconds an attempt, 15 a delivery), so a
run takes some minutes. A scenario the original answers otherwise than its feature expects fails in
the run's result and is still recorded. `go test ./original/gateway-driver/...` without the tag
checks the driver, the receiver and every forged signature against fakes.

## What a stub cannot do

Each stub's README says what it does not reproduce. The ones that change a recording:
- **DreamzPay** is reached by the player's browser, not the gateway; the suite posts its own signed
  webhook, so a recording never calls the stub. Set `DREAMZPAY_SECURE_KEY` to the stub's key.
- **Terminals' secrets**: T365, EuPaymentz and BounceMoney verify webhooks with secrets held on the
  terminal in the original's seed. Seed the local terminals with the stubs' defaults
  (`t365-stub-secret`, `sk-test`, `test-signing-secret-unit-only`).
- **Hosted pages** redirect to `PSP_GATEWAY_BASE_URL`, which inside compose is the gateway's service name.
- **Outbound calls** are in each stub's `GET /__received`; the recorder does not yet attach them to a
  scenario's `outbound` list.

## Recording the players

`players-driver/` drives the original's `casino-service` as the player site, the backoffice and the
game provider do (spec 008; `specs/008-players/research.md` R1): registration, sign-in and sessions,
the profile, the status actions, duplicates. One scenario per scenario of `features/players/*.feature`
the original can show; `NotDriven` says why the rest are not, and `go test ./original/players-driver/...`
checks every name against the features offline.

Its passwords come from the environment, never flags: `EITHEROR_KEYCLOAK_ADMIN_PASSWORD`,
`EITHEROR_OPERATOR_PASSWORD`, `EITHEROR_OUTSIDER_PASSWORD`. Creating the operator and outsider users
in the original's `eitheror` realm, and fetching their tokens, is done by hand.

```bash
cd tests
go run ./original/preflight -original <the original's checkout> -register http://localhost:8091 -brand spinvibe
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/players-$run EITHEROR_ORIGINAL_COMMIT=$(git -C <the original's checkout> rev-parse --short HEAD) \
    go test -tags e2e -count=1 -json ./original/players-driver/... \
      -args -casino-url http://localhost:8091 -keycloak-url http://localhost:8180 -substrate-url http://localhost:9000 \
      -brand spinvibe -operator-client casino-backoffice -operator-user dev-operator \
      -outsider-user <an operator of no brand> > /tmp/players-$run.json
done
go run ./original/merge -run1 /tmp/players-1 -run2 /tmp/players-2 -results1 /tmp/players-1.json -results2 /tmp/players-2.json -out port
```

The ports are the original's KinD stack's: casino-service's node port is 8091, Keycloak's 8180 (8080 is
hugin), and the substrate's twin API is reached through
`kubectl --context kind-eitheror-dev port-forward -n eitheror svc/eitheror-bundle-substrate 9000:9000`.
`dev-operator`'s password is the one the realm-sync job logs. The run of 2026-10-26 (T029) and how it
differed from these steps are in `tests/port/players/README.md`.

## Recording the KYC scenarios

Scenarios 28 and 29 (`e2e-rg-kyc.patch`; spec 009 research R2) run from the original's own suite, on
its KinD stack with the casino pack's MinIO and its `casino-kyc` bucket:

```bash
cd <the original's checkout>/tests/e2e
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/kyc-$run EITHEROR_ORIGINAL_COMMIT=$(git rev-parse --short HEAD) \
  EITHEROR_CASINO_URL=http://localhost:8091 EITHEROR_KEYCLOAK_URL=http://localhost:8180 \
  EITHEROR_SUBSTRATE_URL=http://localhost:9000 TEST_OPERATOR_EMAIL=dev-operator TEST_OPERATOR_PASSWORD=… \
    go test -tags e2e -count=1 -json -run 'TestScenario2[89]_' ./... > /tmp/kyc-$run.json
done
```

The merge files each recording by the original's service it reached first (the casino's routes, or the
realm's token step), so the recordings are moved to `tests/port/kyc/` afterwards. Before the run,
`casino/kyc-status-rollup` must be registered as the casino chart's registration job registers it
(`IS_A player.registered`): the original's `kind-register-casino-functions` recipe registers it again
with `IS_A Player`, a concept no twin carries, and the rollup then never runs. The run of 2026-10-31
(T047) is in `tests/port/kyc/README.md`.

## Recording the payouts

`payouts-driver/` (scenario 30; spec 007 research R2) drives the original's `casino-service` withdrawal
routes as the player site, the backoffice and psp-gateway do: the request and its gates, the terminal
listing, the destinations, the queue and its filters, approve, reject, confirm and mark failed, and the
internal outcome route. One scenario per scenario of `features/payouts/*.feature` the original can show;
`NotDriven` says why the rest are not, `Marked` names the recordings of a declared divergence (plan.md,
*Divergences*), which record the original and assert only what the port shares, and
`go test ./original/payouts-driver/...` checks every name against the features offline.

- Each scenario takes fresh players, registered, verified by the link the original would send, and
  funded through wallet-service's internal deposit route (`setup:`; its internal API, port 9001, which the public port answers 404). Its terminals are written to
  substrate under UUID ids and appended to the brand's terminal index, as merchant-service and scenario
  251 write them, made inactive and taken out of the index when the scenario ends (casino-service reads every terminal the index names at once, and past 64 its connection pool refuses them all as ineligible; scenario 251 leaves its own in the index, so clear them between runs). A brand's limits set by a scenario are put
  back when it ends.
- Identity status (`kyc_status`), deposit turnover and a payout's `NEEDS_REVIEW` are written where the
  KYC rollup, the wallet and the reconciliation sweeper write them; psp-stub's Unity Finance is held
  `pending` before an automated approval, so the scenario, not a webhook, settles the payout.
- The run's tag is in every address it mints, and the queue's scenarios filter by it (`playerSearch`).
  The original's queue reads at most 500 requests across every brand (research R1), so a stack with many
  old requests can hide a run's own; clear old ones, or read the recording before trusting it.

Its secrets and passwords come from the environment, never flags or files: `TEST_OPERATOR_EMAIL` and
`TEST_OPERATOR_PASSWORD` (an operator holding `brand_admin` at the brand: the limits' route needs it),
`EITHEROR_OUTSIDER_USER` and `EITHEROR_OUTSIDER_PASSWORD` (an operator of no brand), and
`WALLET_SERVICE_INTERNAL_SECRET`, the original's internal secret, read from the recording worktree's
environment (on the kind stack, casino-service's config). The outcome route takes it as it is in
`X-Internal-Secret` and wallet-service's internal routes its HMAC of the brand; the driver records
neither header, and the merge redacts `X-Internal-Secret` if a recording ever holds one.

Scenario 251 (`scenario251_withdrawal_cap_lifecycle_e2e_test.go`, four tests) runs beside the driver
from the original's own suite, unchanged, twice on fresh ids, and its recordings are merged the same way:

```bash
cd tests
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/payouts-$run EITHEROR_ORIGINAL_COMMIT=$(git -C <the original's checkout> rev-parse --short HEAD) \
    go test -tags e2e -count=1 -timeout 60m -json ./original/payouts-driver/... \
      -args -casino-url http://localhost:8091 -keycloak-url http://localhost:8180 -substrate-url http://localhost:9000 \
      -wallet-url <wallet-service> -wallet-internal-url <its internal API> -stub-url <psp-stub's Unity Finance> -brand spinvibe \
      -operator-client casino-backoffice > /tmp/payouts-$run.json
done
go run ./original/merge -run1 /tmp/payouts-1 -run2 /tmp/payouts-2 -results1 /tmp/payouts-1.json -results2 /tmp/payouts-2.json -out port

cd <the original's checkout>/tests/e2e
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/s251-$run EITHEROR_ORIGINAL_COMMIT=$(git rev-parse --short HEAD) \
  EITHEROR_CASINO_URL=http://localhost:8091 EITHEROR_KEYCLOAK_URL=http://localhost:8180 \
  EITHEROR_SUBSTRATE_URL=http://localhost:9000 EITHEROR_WALLET_URL=<wallet-service> \
  EITHEROR_WALLET_INTERNAL_URL=<its internal API> EITHEROR_WALLET_INTERNAL_SECRET=… \
  TEST_OPERATOR_EMAIL=dev-operator TEST_OPERATOR_PASSWORD=… \
    go test -tags e2e -count=1 -json -run 'TestScenario251_' ./... > /tmp/s251-$run.json
done
cd <this repository>/tests
go run ./original/merge -run1 /tmp/s251-1 -run2 /tmp/s251-2 -results1 /tmp/s251-1.json -results2 /tmp/s251-2.json -out port
```

psp-gateway must be pointed at psp-stub (`compose.override.yml`'s settings) and read terminals from
merchant-service, which serves the terminal's credentials the driver writes. The merge files scenario
251 by the original's service it reached first (the operator's sign-in, so `realm/`), and its
recordings are moved to `tests/port/payouts/` afterwards, as the KYC scenarios' were. Any gate the driver
could not reach is listed, with its reason, in `tests/port/payouts/README.md`.

The run of 2026-10-31 (casino-service at the original's `e7d8f2de`, the rest of the stack at `a78decf1`)
made `tests/port/payouts/`: the driver's 56 and scenario 251's four, every one `pass` on both runs. Its
README says where that run differed from these steps.

## Recording the rewards

`rewards-driver/` (spec 011 research R2, T065) drives the original's `casino-service` reward routes for
the scenarios of `features/rewards/*.feature` its Go suite does not reach: the #730 gates (the duplicate
check in progress, its ten-minute window, the weak duplicate signal, the brand's kill switch, and
Customer.io's award told to try again), the segment and tier rules, the operator's free bonus and free
rounds with no offer, the revoke of free rounds (unplayed, and played out), a reclaim with no baseline, a
revoke with no mode, a cancel of a reward the player does not hold, the preview, the reorder, the delete
and the operator's two reward lists. `NotDriven` names, for every other scenario, the suite's test that
records it or why the original cannot show it, and `go test ./original/rewards-driver/...` checks every
name against the features offline.

- Each scenario takes a fresh player with no names (so no identity hash), registered, verified by the link
  the original would send and signed in, and waits for the registration's duplicate check to end before
  writing its own flags (`pending_duplicate_check`, `no_deposit_offer_blocked`, `suspected_duplicate`,
  `registered_at`, `segments`, `vip_tier_rank`) to the player twin, where the detector writes them.
- Offers are written to substrate as scenario 21's `s21CreateOffer` writes them and deactivated when the
  scenario ends. The webhook's signing key is a made-up one written to the brand's legacy CRM config, as
  scenario 21 does, and the config is put back afterwards. Played-out free rounds are marked `used` where
  settle-free-spins-round marks them.
- The kill switch (`casino-disable-multi-account-detection`) is given a strategy for the brand alone in
  Unleash's admin API, enabled, and removed afterwards; the claim is made again until casino-service's
  Unleash client has read it.
- On the kind stack fake-st8 serves no `/api/operator/v1/bonus/offers`, so the original cannot list spin
  values (it answers 502 and lets every value through) and never answers `not_configured`: those
  scenarios are `NotDriven`, and "free rounds given when the game provider cannot say which spin values it
  offers go ahead" is what the stack shows.

The Go suite's reward scenarios (spec 011 Recordings) need two things on the kind stack:

- **Emails that stay distinct after the duplicate check strips digits.** From #730 casino-service strips
  digits from an email's local part and counts a shared result from the same IP within 24 hours as a strong
  duplicate signal. The suite's emails are built from hex run ids, so a second run's players were
  duplicates of the first's (`SUSPECTED_DUPLICATE`, `invalid_code`). `e2e-recording.patch` spells the run
  id's digits as letters in scenarios 16, 18 and 19's emails (`recLetters`).
- **The fake-st8 launches first, on a freshly restarted fake-st8.** A test with an ST8 harness (19, 254,
  the bonus bust) registers the suite's own key with the adapter, which replaces fake-st8's, after which
  fake-st8's launch answers "session expired". Each run restarts fake-st8, runs `FreeSpinsPlay_` and
  `244_` alone, then the rest, then scenario 23 by `test-e2e-cadence`'s steps with `-json`. The suite's
  `WalletInternalURL` is wallet-service's port 9001, forwarded to 19001; substrate to 18080.

Its secrets and passwords come from the environment: `TEST_OPERATOR_EMAIL` and `TEST_OPERATOR_PASSWORD`
(brand_admin at the brand) and `EITHEROR_UNLEASH_TOKEN` (Unleash's admin token; without it the kill
switch's scenario is skipped and writes nothing). The webhook's signature and timestamp and the Unleash
token are sent and never recorded.

casino-service's Unleash token is `*:*`, which reads Unleash's `default` environment; the kind stack's
`default` project does not carry it, so add it once (`POST /api/admin/projects/default/environments`
with `{"environment":"default"}`) and run with `-unleash-environment default`. Unleash answers on host
port 4242 and fake-st8 on 8096 (their node ports' host mappings).

```bash
kubectl --context kind-eitheror-dev -n eitheror port-forward svc/eitheror-bundle-substrate 18080:9000 &
cd tests
for run in 1 2; do
  EITHEROR_RECORD_TO=/tmp/rewards-$run EITHEROR_ORIGINAL_COMMIT=$(git -C <the original's checkout> rev-parse --short HEAD) \
    go test -tags e2e -count=1 -timeout 60m -json ./original/rewards-driver/... \
      -args -casino-url http://localhost:8091 -keycloak-url http://localhost:8180 -substrate-url http://localhost:18080 \
      -fake-st8-url http://localhost:8096 -unleash-url http://localhost:4242 -unleash-environment default -brand spinvibe \
      -operator-client casino-backoffice > /tmp/rewards-$run.json
done
go run ./original/merge -run1 /tmp/rewards-1 -run2 /tmp/rewards-2 -results1 /tmp/rewards-1.json -results2 /tmp/rewards-2.json -out port
```

## Recording the engagement

Spec 014 research R2: the Go suite's scenarios that make CRM traffic, with every call the original makes
to Customer.io answered by `crm-stub` and attached to the scenario's recording, and `engagement-driver/`
for what the suite never reaches.

The original hard-codes Customer.io's hosts (`CustomerIOClient.scala:72-76`,
`tl/runtime/capabilities/customerio_dispatch/cio_client.go:23-35`), so a recording needs
`e2e-crm.patch` applied to the recording checkout and both changed parts rebuilt: casino-service, and
the TL runner every `notify-*` function image carries (`just kind-build-casino-pack`, which rebuilds
only what changed; the guests are unchanged, so no TinyGo build). Without the patch the original
would call Customer.io itself, and `preflight -crm` cannot see that: check casino-service's and a
`notify-*` pod's environment before the first run.

The patch also lets push-gateway take the issuer Keycloak signs with, `KEYCLOAK_ISSUER_BASE_URL`.
Its `MultiRealmJwtValidator.fromEnv` builds each realm's validator from `KEYCLOAK_URL` alone, unlike
substrate-iam's other validators, and on kind Keycloak signs every token
`https://auth.eitheror.local/realms/<realm>`. Without it push-gateway refuses every player's
stream 401, and no stream scenario can be recorded. Rebuild push-gateway
(`deploy/kind/build-and-load.sh --component push-gateway`), set
`KEYCLOAK_ISSUER_BASE_URL=https://auth.eitheror.local` on `deploy/eitheror-bundle-push-gateway`,
and port-forward it to 18096. Its realms stay `casino-spinvibe` alone, as `bundle/helm/values.yaml`
has them, so an operator's token is still refused 401: that is the original's own answer.

Scenario 21's tests and the free-spins grant put the brand's CRM configuration back to what they
found when they end, which on a fresh stack is empty. Seed again (`crm-seed`) before each group of
scenarios and before the driver.

On kind, psp-gateway points at the providers' sandboxes and an ngrok tunnel. Point it at psp-stub on
the host first, with compose.override.yml's settings through `host.docker.internal`.

`affiliate_status_crm` (spec 013's) calls Track's
`/api/v1/events`, which the stub answers 404; no engagement scenario reaches it.

On the kind stack the stub runs on the host and the pods reach it through Docker's host name:

```bash
git -C <the recording checkout> apply ../ankka-modules/tests/original/e2e-crm.patch
cd tests && go build -o stubs/bin/ ./stubs/crm-stub && stubs/bin/crm-stub &
kubectl --context kind-eitheror-dev -n eitheror set env deploy/<casino-service> deploy/<each notify-* function> \
  CUSTOMERIO_TRACK_URL=http://host.docker.internal:18201 CUSTOMERIO_APP_URL=http://host.docker.internal:18202
go run ./original/preflight -original <the recording checkout> -register http://localhost:8091 -crm http://localhost:18201,http://localhost:18202
TEST_OPERATOR_PASSWORD=… go run ./original/crm-seed -casino-url http://localhost:8091 -keycloak-url http://localhost:8180 \
  -brand spinvibe -operator-client casino-backoffice -saved /tmp/crm-config-spinvibe.json
```

Then, for each run on fresh ids, with the stub's log reset first (`curl -X POST localhost:18201/__control -d
'{"mode":"reset"}'`): the suite's scenarios 40, 16, 21, 30, the RG and KYC scenarios of
`e2e-rg-kyc.patch`, `TestScenarioFreeSpinsPlay_CustomerIOGrant` (operator credentials) and
`scenario_free_spins_stacking`, run as *Recording the rewards* runs them; then `engagement-driver/`;
then `go run ./original/crm-captures -dir /tmp/engagement-$run`. That attaches to a recording each
call whose person (`identifiers.id`, `identifiers.email` or `to`) its steps name, with headers
dropped and any `message_data` value whose key names a token, link or code redacted. Merge as for
any service, into `tests/port/engagement/`. Scenarios 21 and stacking are already under
`tests/port/rewards/` and are replayed from there. Afterwards, `crm-seed … -restore`.

## Recording the reports

`reporting-driver/` (spec 015 research R18, T070) drives the original's `casino-service` at the routes
spec 015's `reporting` takes over, which its Go suite never calls: the six reports under
`/v1/casino/backoffice/{brand}/reports`, the dashboard's eight reads under `…/dashboard`, and the dispute
report under `…/players/{id}/dispute-report`. One recording per row of
`specs/015-reporting/contracts/recording.md`, and per suffix of a `-*` row (the trend's four ranges, the
rankings' two, and the dispute report's five 400s and two 404s, named in `Wildcards`): 31 in all. `go
test ./original/reporting-driver/...` checks every name against that table offline; `NotDriven` is
empty, since the original can show every one.

- First the Reports tab is shown for the brand alone: casino-service reads the `backoffice-reporting-tab`
  flag from Unleash for the brand the path names, and answers `404 not_found` when it is off (as it is
  where the flag was never made). The driver creates the flag and the `brandId` context field when
  missing, gives the flag a strategy naming the brand, enables it, waits until `/reports/ggr` answers,
  and takes all of that back when the run ends. Without `EITHEROR_UNLEASH_TOKEN` the flag is taken as
  it is, and the run waits for it to be on.
- Then `reporting-seed` sows, through the original's own routes, a player registered, verified by the
  link the original would send and signed in (the login session, found through the backoffice's session
  list); a deposit through wallet-service's internal route, as payouts-driver makes one; two game
  sessions launched within that login session and bound at fake-st8; five rounds staked and settled
  through fake-st8's `/test/bet`, `/test/win` and `/test/lose`, which call the ST8 adapter as ST8 does; the
  operator's bonus with no offer; and the player's own permanent exclusion, last. It waits until the
  rounds and the activity feed show them. Every step of it is `setup:` or `observe:`, so a replay
  compares nothing in it; it is kept so a reader sees what the figures rest on.
- Every recording names the seed's values (`{playerId}`, `{playerSessionId}`, `{gameSessionId}`,
  `{otherGameSessionId}`) and the period (`{from}`, `{to}`: the thirty days to today, UTC, as the
  backoffice sends them). A compared step also keeps the answer's `Content-Type` and
  `Content-Disposition`, since a dispute report's shape is in them.
- `reports-flag-off` asks all six reports of `-flag-off-brand`, a brand the flag's strategy does not
  name (it need not exist: the original reads the flag before anything else), recorded as
  `{flagOffBrand}`. If the flag has a strategy of its own that admits every brand, that recording fails.
- The original's figures are its twenty-player sample's, so the parity tests (T071) compare shapes; the
  dispute report's reference number and generation time differ on every run, and the merge marks the
  whole document as varying.

Its secrets and passwords come from the environment, never flags: `EITHEROR_OPERATOR_PASSWORD`,
`EITHEROR_SUPPORT_PASSWORD`, `WALLET_SERVICE_INTERNAL_SECRET` (casino-service's config on the kind
stack) and `EITHEROR_UNLEASH_TOKEN` (Unleash's admin token). The wallet's signature and Unleash's token
are sent and never recorded.

Two operators in the original's `eitheror` realm, created by hand:

| User | Realm roles | Attributes | For |
|---|---|---|---|
| `EITHEROR_OPERATOR_USER` (`dev-operator` does) | `platform_admin`, or `brand_admin` or `resource_admin` | a scope that holds the brand (`eitheror_scope_level` `platform`, `eitheror_scope_id` `*`) | every recording, and the seed's session list, rounds and bonus |
| `EITHEROR_SUPPORT_USER`, e.g. `reporting-support` | `support_agent` only | the same scope | `reports-refused-role`: the reports refuse it (`403`) and the dashboard admits it; without it that recording is skipped |

casino-service's Unleash token is `*:*`, which reads Unleash's `default` environment (see *Recording the
rewards* for adding it to the `default` project); run with `-unleash-environment default`. Restart
fake-st8 first if a run of the original's suite has registered its own ST8 key since. The ports are the
kind stack's: casino-service 8091, Keycloak 8180, fake-st8 8096, Unleash 4242; wallet-service's internal
API is forwarded:

```bash
kubectl --context kind-eitheror-dev -n eitheror port-forward svc/wallet-service 19001:9001 &
cd tests
go run ./original/preflight -original <the original's checkout> -register http://localhost:8091 -brand spinvibe
for run in 1 2; do
  rm -rf /tmp/reporting-$run
  EITHEROR_RECORD_TO=/tmp/reporting-$run EITHEROR_ORIGINAL_COMMIT=$(git -C <the original's checkout> rev-parse --short HEAD) \
    go test -tags e2e -count=1 -timeout 30m -json ./original/reporting-driver/... \
      -args -casino-url http://localhost:8091 -keycloak-url http://localhost:8180 -fake-st8-url http://localhost:8096 \
      -wallet-internal-url http://localhost:19001 -unleash-url http://localhost:4242 -unleash-environment default \
      -brand spinvibe -flag-off-brand reports-off -operator-client casino-backoffice > /tmp/reporting-$run.json
done
go run ./original/merge -run1 /tmp/reporting-1 -run2 /tmp/reporting-2 -results1 /tmp/reporting-1.json -results2 /tmp/reporting-2.json -out port
```

`just reporting-record` runs the two runs and the merge with these defaults. The merge writes
`tests/port/reporting/`, where T071's parity tests read the recordings.

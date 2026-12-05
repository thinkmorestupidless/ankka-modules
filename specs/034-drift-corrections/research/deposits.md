# Plan research: deposits (FR-001, FR-002, FR-003, FR-013, FR-004, FR-017)

MODULES paths are relative to `~/Documents/projects/eitheror/ankka-modules` (branch
`034-drift-corrections`, working tree). ORIGINAL paths are at `origin/main` of `eitheror-platform`,
which is now `263c32f1b`, two commits past the spec's `3eac7e33a`; of the files cited here only
`CashierRoutes.scala` changed in between (55 lines), and the behaviour cited is as described at
`origin/main`. Nothing was built or run: every claim below is from reading.

Short names: `merchant/…` = `services/merchant/src/main/scala/io/eitheror/casino/merchant/…`,
`psp/…` = `services/psp-gateway/src/main/scala/io/eitheror/casino/pspgateway/…`,
`wallet/…` = `services/wallet/src/main/scala/io/eitheror/casino/wallet/…`,
`rg/…` = `services/responsible-gambling/src/main/scala/io/eitheror/casino/rg/…`.

---

## FR-001: abandon is not an outcome

### 1. Verdict: PARTLY REAL

The payment does end on abandon (real). The drift's second claim, that abandon publishes
`payment.failed` and sends the player "deposit failed", is refuted for MODULES.

- MODULES ends the payment: `merchant/cashier/Commands.scala:147-156` `abandon` calls
  `DepositWorkflow.fail` with `FailInput(Some(FailureReason.AbandonedCode), FailureReason.Abandoned, …)`;
  `merchant/deposits/DepositWorkflow.scala:152-154` accepts it while open, `recordFailureStep`
  `:255-258` records `Failed` and `.thenEnd`. `it/DepositWorkflowSuite.scala:150-159` asserts today
  that the read is `FAILED` with `player_abandoned`.
- MODULES does not publish `payment.failed` for it: `merchant/deposits/OutcomeReporter.scala:25-29`
  reports a `Failed` whose code is `player_abandoned` as outcome `"abandoned"`; the wallet publishes
  `PaymentAbandoned` for that kind (`wallet/payments/PaymentEntity.scala:30`,
  `wallet/publish/Facts.scala:211-213`); engagement sends `payment_failed` only for `PaymentFailed`
  and `PaymentExpired` (`services/engagement/…/events/Events.scala:71-72`), `PaymentAbandoned` falls
  to `case _ => Vector.empty`. Reporting records it as ended `abandoned`
  (`services/reporting/…/intake/Payment.scala:69-71`).
- ORIGINAL: commit `e192ef5c6` (#817, 2026-11-11).
  `substrate/merchant-service/src/main/scala/io/eitheror/merchant/CashierRoutes.scala:1485-1515`
  `handleAbandon`: ownership check, terminal → ok, otherwise only writes `abandoned_at` on the twin
  ("Deliberately not an outcome"). The read returns `abandonedAt` (`:2365-2372`).

So the money defect is real: an abandoned payment is terminal, and the capture that follows is
dropped (FR-002).

### 2. Decision

- `merchant/payments/Payment.scala`: new command `abandon(at: Instant)` and event
  `PaymentEvent.Abandoned(at)`. Persisted when the payment is not terminal and has no `abandonedAt`;
  otherwise replies the state unchanged (a repeat and an abandon of a captured payment change
  nothing). `PaymentState` gains `abandonedAt: Option[Instant] = None`.
- `merchant/cashier/Commands.scala:147-156`: `abandon` calls `Payment.abandon`, not the workflow,
  then returns the read. The token/ownership check is unchanged.
- `merchant/deposits/DepositWorkflow.scala`: unchanged for this FR. The workflow stays `Awaiting`,
  its deadline timer runs, `expireStep` `:204-211` expires it as today, so "an abandoned payment
  whose payment provider never answers expires at its deadline" needs no new code.
- `merchant/payments/PaymentRead.scala:15-40`: adds `abandonedAt`.
- `merchant/deposits/OutcomeReporter.scala`: `Abandoned` reports nothing. The existing mapping of
  `Failed(player_abandoned)` to `"abandoned"` stays, for events already in a journal.
- `merchant/payments/PaymentsView.scala:60-77`: `Abandoned` leaves the row as it is (optionally an
  `abandonedAt` column; not required by any scenario).
- `services/ingest/…/api/Described.scala:33` `Payment` gains `abandonedAt` (and FR-002's three
  fields); `services/ingest/openapi.player.json` regenerated (`just describe ingest`);
  `sdk/player/src/core/shapes.ts` regenerated (`just player-sdk-generate`).
- SDK behaviour: none. `sdk/player/src/core/deposit.ts:215-222` already fires the abandon and stops
  polling without reading the answer. `sdk/player/src/testing/doubles.ts:308` answers
  `{status:"FAILED", failureCode:"player_abandoned"}` and must answer the open payment with
  `abandonedAt`.

### 3. Rationale and alternatives

- Rationale: the entity records the fact; the workflow has nothing to decide, so it is not asked.
  This is the original's shape (one property written, nothing else).
- Alternative, a workflow command that records `abandonedAt` in the flow state: rejected, the flow
  state is not what the read serves and nothing in the flow depends on it.
- Alternative, keep publishing a `payment.abandoned` fact at abandon time (non-terminal): rejected,
  see open decision 7a.

### 4. Stored data and wire

- New stored event `Abandoned` in `PaymentEvent` (serializer `merchant.payment-event`, discriminator
  `type`); new optional state field `abandonedAt`. Old journals read: `MerchantCodecs.stored` leaves
  absent/default fields out and reads them as defaults; no old event changes shape.
- Wire: `abandonedAt` on the payment read (merchant and ingest, player-facing openapi). The abandon
  route's answer changes from `FAILED/player_abandoned` to the open payment.
- Facts: `payment.abandoned` is no longer published by anything (the family stays in the contract).
  No route, config key or manifest value.

### 5. Tests

| Scenario (`features/payments/deposits.feature`) | Bound | Level |
|---|---|---|
| a player abandoning … leaves the payment open with the time it was abandoned (`:54-58`) | `services/merchant/src/test/…/features/DepositsFeatures.scala` (replaces the step at `:115-118`) | bound feature, whole service |
| an abandoned payment whose payment provider never answers expires at its deadline (`:78-81`) | same | bound feature |

- Fails on today's code: the first scenario ("the payment stays open", today `Failed`), and
  `DepositWorkflowSuite` "a player abandoning with the cashier ticket fails the payment as
  abandoned" (`:150-159`) rewritten to assert open + `abandonedAt`.
- Unit: `payments/PaymentSuite` (abandon records once; after terminal records nothing);
  `OutcomeReporterSuite` (Abandoned reports nothing; old `Failed(player_abandoned)` still maps).
- Parity: the recording `tests/port/merchant/a player abandoning the session with its cashier ticket
  fails the payment as abandoned and reaches the brand.json` was taken before #817 and now
  contradicts the original. The spec defers retaking recordings, so `port/Parity.scala` needs a
  declared `Divergence` for that recording's abandon answer and following read (status, failure
  fields), with the reason "the original changed in #817; recording to be retaken".
- SDK: `sdk/player/tests/unit/deposit.test.ts:228`, `tests/features/deposit.steps.ts:356`,
  `tests/contract/clients.test.ts:190`, `features/player-site/deposit.feature:139` follow the double.

### 6. Amends

- Spec 004 FR-024 (`specs/004-merchant/spec.md:501-503`, "abandon MUST fail the payment
  `player_abandoned`"), SC-003 (`:610`), `contracts/commands.md:57-59`, `contracts/facts.md:27`,
  `contracts/recording.md:50,53`, `data-model.md:149-158,190`.
- Spec 006 FR-006 text on abandon (`specs/006-ingest/spec.md:118-119,328`): the answer's shape only.
- Spec 002 wallet: `abandoned` stays an accepted outcome kind, now unused by merchant.

### 7. Risks and open decisions

- **7a. Should anything be published when a player abandons?** Options: (i) nothing, as the original
  (recommended); (ii) keep a `payment.abandoned` fact, re-meant as "the player left", not terminal.
  Reporting treats `PaymentAbandoned` as an end (`intake/Payment.scala:71`), so (ii) needs reporting
  changed too. With (i) reporting's funnel loses "abandoned" as an outcome: those payments now read
  expired (or captured). Recommendation: (i); if the funnel number matters, derive it later from
  `abandonedAt`.
- Not bigger than small.

---

## FR-002: a capture supersedes failed or expired

### 1. Verdict: REAL

- MODULES drops it at three places: `merchant/api/CaptureRoutes.scala:65`
  (`if p.status == Status.Failed || p.status == Status.Expired then acknowledged`);
  `merchant/deposits/DepositWorkflow.scala:147-149` (`if !currentState.open then effects.reply`);
  `merchant/payments/Payment.scala:140-141` (capture refused when `terminal`). The gateway is
  answered 200, so the provider stops retrying and the money stays at the provider uncredited.
- ORIGINAL (`e192ef5c6`): `CashierRoutes.scala:2579` `SupersedableStatuses = Set(Failed, Expired)`;
  `supersededOutcomeProps` `:2587-2598` moves `failure_code`, `failure_reason`, `failed_at`,
  `expired_at` to `superseded_*`, blanks the live fields and sets `superseded_status`;
  `handleFail` `:2250-2257` and the sweep refuse the reverse. `retractSupersededOutcome` `:2611+`
  retracts the earlier failed/expired concepts so its engagement rules do not re-send "deposit
  failed": an artefact of its concept model with no counterpart in MODULES (facts are published
  once).

### 2. Decision

- `merchant/deposits/DepositWorkflow.scala` `capture` (`:147-149`): admit when
  `open || status == Failed || status == Expired`, transition to `recordCaptureStep` then
  `creditStep` as an ordinary capture. Captured, credit-refused and captured-no-brand states still
  reply the current state (a repeat). This reuses the credit, backoff, final-refusal and operator
  retry paths and the wallet's key (`paymentId`), so the credit is exactly once by the same
  mechanism as today (`:225-243`; the wallet's deposit flow id is `<player>/<currency>/<paymentId>`).
- `merchant/payments/Payment.scala`: `capture` accepts a payment whose status is failed or expired
  (still a no-op when captured). The fold of `Captured` over a failed/expired state moves
  `status`, `failureCode`, `failureReason` (and `failedAt`/`expiredAt`) to new fields
  `supersededStatus`, `supersededFailureCode`, `supersededFailureReason`, `supersededAt`, and blanks
  the live ones. `fail` (`:156-157`) and `expire` (`:159-160`) are unchanged: they refuse a terminal
  payment, so nothing supersedes a capture, and a second failure does not supersede a failure.
- `merchant/api/CaptureRoutes.scala`: delete the early acknowledge at `:65`. The poll at `:67-73`
  (`CaptureSettled || ended`) is unchanged.
- `merchant/payments/PaymentRead.scala`: adds `supersededStatus`, `supersededFailureCode`,
  `supersededFailureReason` (with FR-001's `abandonedAt`), as the original's read (`:2365-2372`).
- `merchant/payments/PaymentsView.scala:60-77`: `Captured` clears the row's failure columns (today
  it assumes none).
- `merchant/deposits/OutcomeReporter.scala`: unchanged. `Captured` is not reported by merchant; the
  wallet publishes `payment.captured` from its own `DepositConfirmed`.
- Ingest `Described.Payment`, `openapi.player.json`, generated SDK shapes: the three fields.

Re-entering an ended workflow: in ankka 0.18 a command's `transitionTo` on an ended workflow is
persisted and run (`ankka/modules/runtime/…/WorkflowEngine.scala:159-285` has no terminal guard;
`WorkflowHost.scala:169-175` sets `status = Running, pending = Some(step)` after
`Event.TransitionedTo`, also after `Event.Ended` `:189`). The documentation does not say so
(`docs/build/workflows.md:1345-1347` covers only a workflow in progress) and no ankka test covers
it. See risk 7b.

### 3. Rationale and alternatives

- Rationale: one capture path. The credit's exactly-once rests on the wallet's key, which a late
  capture uses unchanged.
- Alternative, a second workflow per late capture (`late-capture/<paymentId>`): duplicates the
  credit, backoff and refusal steps and the operator retry; rejected as larger with no gain.
- Alternative, credit from the route without a workflow: loses durable retry when the wallet is
  down; rejected.
- Alternative, stop ending the workflow on failed/expired (`thenPause()` in place of `thenEnd`, as
  the credit-refused state already does): documented behaviour, but every failed payment then keeps
  a live workflow for ever. This is the fallback if 7b goes the other way.

### 4. Stored data and wire

- State fields `supersededStatus`, `supersededFailureCode`, `supersededFailureReason`,
  `supersededAt` on `PaymentState` (optional, default `None`). No new event: `Captured` is the
  event; its fold changes only for a sequence (Failed/Expired then Captured) that no existing
  journal contains, since `Payment.capture` refuses it today. Old journals replay to the same state.
- `DepositFlow` state: no new field.
- Wire: three optional fields on the payment read (merchant, ingest, player openapi). No route,
  config key or manifest value.
- Facts: none new. A superseded payment has published `payment.failed` or `payment.expired` once and
  then `payment.captured`. Nothing is retracted. Reporting already overwrites the outcome with
  `captured` (`services/reporting/…/intake/Payment.scala:87-90`) and its day roll-up counts only
  `Initiated` and `Captured` (`day/ToDays.scala:48-56`), so nothing is double-counted.

### 5. Tests

| Scenario (`features/payments/deposits.feature`) | Bound | Level |
|---|---|---|
| a capture for an abandoned payment captures it and confirms the deposit to the wallet once (`:60-64`) | merchant `DepositsFeatures.scala` | bound feature |
| a capture for a failed or expired payment captures it, confirms the deposit once and keeps the outcome it superseded (`:66-76`) | same | bound feature |

- Fail on today's code: both rows of the outline (payment stays failed/expired, `kit.wallet.depositsOf`
  is empty). The abandoned scenario fails today for the same reason (abandon = failed).
- Integration, `it/DepositWorkflowSuite.scala` (new, all fail today): a capture after a failure
  credits once and the read carries the superseded status, code and reason; a capture after an
  expiry the same; the same capture again calls the wallet nothing more; a failure after a
  superseding capture changes nothing; a superseding capture with the wallet down waits and credits
  once (proves the re-entered workflow runs its retry). This last one is the test of 7b.
- Existing "a capture and a failure sent together leave exactly one recorded" (`:177-188`) still
  holds as written (captured with no live failure code, or failed with no capture) but its second
  branch becomes unreachable once the capture is processed; tighten it to "one wallet deposit, and
  captured".
- Existing "a command after a terminal status records nothing (FR-019)" in `PaymentSuite.scala:24`
  splits: capture after failed/expired records; everything else after terminal records nothing.
- Unit `PaymentSuite`: the fold moves the failure to `superseded*` and blanks the live fields.

### 6. Amends

- Spec 004 FR-019 (`specs/004-merchant/spec.md:460-461`, "one for a terminal payment MUST be
  acknowledged and change nothing"): except a capture for a failed or expired payment. FR-020
  (`:465-473`) on expiry is unchanged. `contracts/commands.md:57-59`, `data-model.md:149-158`.
- Spec 006 / 031: the described `Payment` shape (generated).

### 7. Risks and open decisions

- **7b. Is commanding an ended workflow back into a step intended in ankka?** The 0.18 source does
  it; the docs are silent; there is no ankka test. Options: (i) rely on it, held by the integration
  test above, and add the sentence and a test to ankka (recommended: it is your platform, and the
  behaviour is what a late command needs); (ii) `thenPause()` on failed/expired so the workflow
  never ends. If (i) is not intended, take (ii); the rest of the design is the same.
- The player has already been sent `payment_failed` by engagement when a failure is superseded. It
  cannot be unsent; the original has the same gap in practice (its retraction only stops a
  re-send). No `payment.captured` suppression is wanted: the player should hear the deposit landed.
- A payment that failed and is then captured for a player now on a break lands in FR-017's path
  (refused, case). Correct, and worth one integration test in the wallet suite rather than here.
- Not bigger than small.

---

## FR-003: Gigadat's webhook parameter

### 1. Verdict: REAL

- MODULES: `psp/providers/gigadat/Gigadat.scala:252-257` `locate` reads only
  `raw.query.get("transactionId")`; `locatePayout = locate` (`:261`). Worse than the drift says:
  `psp/api/WebhooksEndpoint.scala:47` `QueryNames = Vector("transactionId","status","type","merchantId","brandId")`
  never copies `transaction` into `Raw.query`, so a webhook naming only `transaction` finds nothing
  and is acknowledged (`specs/005-psp-gateway/spec.md:404-409`), i.e. silently lost.
- ORIGINAL: commit `d31dcc46d` (#852, 2026-11-24), `services/psp-gateway/internal/handler/gigadat.go`:
  `txnRef := q.Get("transaction")`, falling back to `transactionId`.

### 2. Decision

- `WebhooksEndpoint.scala:47`: add `"transaction"` to `QueryNames`.
- `Gigadat.scala:252-257`: `locate` reads `transaction`, then `transactionId` when absent or empty.
  `locatePayout` follows.
- `tests/stubs/gigadat/provider.go` (and its `README.md:28`): the stub sends
  `?transaction=<txn>&status=…`, as Gigadat does, so the integration suites exercise the real name.

### 3. Rationale and alternatives

- As the original. Alternative, accept either with `transactionId` first: rejected, the original's
  order is the provider's current behaviour.

### 4. Stored data and wire

- None stored. Wire: the webhook route accepts one more query parameter. No fact, config or manifest.

### 5. Tests

| Scenario | Bound | Level |
|---|---|---|
| `features/payments/providers.feature:91-99` a webhook naming its reference under either name … (outline) | `services/psp-gateway/src/test/…/features/ProvidersFeatures.scala` | bound feature over the service and psp-stub |
| `features/payments/withdrawal-payments.feature:49` the payout's webhook by `transaction` | `…/features/WithdrawalPaymentsFeatures.scala` | bound feature |

- Fails on today's code: the `transaction` row of the outline and the payout scenario.
- Unit: `providers/GigadatSuite.scala:52` gains `transaction`, both, and neither.
- Recordings under `tests/port/psp-gateway/…/gigadat.json` use `transactionId` and still replay
  (the fallback); retaking them is out of scope per the spec.

### 6. Amends

- Spec 005 `contracts/routes.md:40` (`?transactionId=&status=` → `?transaction=` or
  `?transactionId=`), `research.md:82,86,286`.

### 7. Risks and open decisions

- None. Small.

---

## FR-013: Gigadat's source addresses

### 1. Verdict: REAL

- MODULES has no source check anywhere: `WebhooksEndpoint.scala:16` `acl = Routes.public`, `:35`
  `postBody("/gigadat")` goes straight to `deposit(...)`; `Gigadat.scala:20-21` records that the
  original authenticates nothing. Spec 005 left it as an open product decision
  (`specs/005-psp-gateway/spec.md:151-152`, `:630-632`).
- ORIGINAL (`d31dcc46d`): `handler/gigadat.go` checks the source first
  (`len(allowedSources) > 0 && !Contains` → `403 "forbidden"`); `handler/sourceip.go`
  `ParseSourceAllowlist` (comma-separated CIDRs or bare addresses, a bare address is /32 or /128,
  blanks skipped, any bad entry an error) and `webhookSourceIP` (`X-Real-IP`, else the last
  `X-Forwarded-For` entry, else the socket); `cmd/psp-gateway/main.go:143-148` fatal on a malformed
  list, a warning when empty; `config.go:68-73,231` `GIGADAT_WEBHOOK_SOURCE_IPS`.

### 2. Decision

**The setting.** `psp/Settings.scala`: `gigadatWebhookSources: Vector[Cidr]` from
`GIGADAT_WEBHOOK_SOURCE_IPS`, parsed in `fromEnvironment` with the original's grammar. A bad entry
is a `Left` naming the variable, which already stops the service
(`PspGatewayService.scala:47`). Empty: check off, one warning at start. A small pure `Cidr`
(parse, contains; IPv4 and IPv6) in psp-gateway with its own unit suite.

**Where it is configured.** It is an installation setting, not a merchant credential: the address
range is Gigadat's, the same for every sub-brand. `shared/payments/manifest.json:31-52` gains
`"GIGADAT_WEBHOOK_SOURCE_IPS": "setting:GIGADAT_WEBHOOK_SOURCE_IPS"` beside
`GIGADAT_BASE_URL`; both `installation/overlays/*/settings.env` gain the key (empty);
`installation/README.md` says what it is.

**The check.** In `WebhooksEndpoint` on `/gigadat`, before `locate`: when the list is non-empty and
the sender's address is not in it, answer `403` text `forbidden` (`Reply.text(403, "forbidden\n")`
through `Refusal.reply`), log the address, move nothing. An address that cannot be read is outside.

**Which address.** In ankka 0.18 a Scala service never sees the socket's address
(`ankka/modules/http/…/HttpServer.scala:1034` `remoteAddress = None`); it sees the request's
headers. The gateway is Envoy Gateway (`ankka/docs/platform/networking.md:17-20`), which appends the
peer it accepted the connection from to `X-Forwarded-For`; ankka documents this for web-hosted
services ("its last entry is the gateway's and the ones before it are whatever the client sent",
`ankka/docs/reference/web-hosting.md:54-56`) and MODULES' player SDK already reads it that way
(`sdk/player/src/server/context.ts:20-27`). So: the **last** `X-Forwarded-For` entry. Do not read
`X-Real-IP` (the original's first choice): ankka's gateway does not set it, so a sender could.
MODULES reads the *first* entry today in three services (`ingest/shape/Shape.scala:25`,
`players/clients/Geo.scala:27-31`, `attribution/api/TrackEndpoint.scala:65,110`), which is FR-012's
defect; this check must use the helper FR-012 introduces, not a second reading of the header.

**Readiness.** `tools/modules/…/Readiness.scala` evaluates only the core's `requires[]` over the
vendor's installation facts. "Gigadat enabled with no source addresses" is not such a fact and the
control plane will not report it. Add one tool-side condition evaluated from the installation's
settings (the values that resolve `setting:GIGADAT_BASE_URL` and
`setting:GIGADAT_WEBHOOK_SOURCE_IPS` when `shared/payments` is rendered):

- "enabled" at installation level = `GIGADAT_BASE_URL` non-empty. Gigadat terminals are chosen per
  sub-brand in the shared `payments` project, but none can be used without the base URL
  (`specs/005-psp-gateway/research.md:305`, `502 provider_not_configured`), and the tool cannot see
  terminals. The gke overlay has `GIGADAT_BASE_URL=` empty today, so it stays fit as written.
- enabled and `GIGADAT_WEBHOOK_SOURCE_IPS` empty or malformed → the condition fails, named
  "the payment provider's source addresses"; a real-money brand is refused as for backups
  (`BrandCommands.realMoney`, `Main.checked`).

### 3. Rationale and alternatives

- An installation setting matches how `GIGADAT_BASE_URL` already arrives and makes the readiness
  check possible without reading merchant's data.
- Alternative, per-credential addresses held by `merchant`: rejected; the range is the provider's,
  and the modules tool could never see it.
- Alternative, the gateway refusing to start when Gigadat is enabled with no addresses: rejected by
  the spec (empty turns the check off, for local and test installations), and the gateway does not
  know whether the installation takes real money.
- Alternative, a Cloud Armor rule on the path (`installation/overlays/gke/cloud-armor.yaml`): a good
  second layer on GKE, but not testable in the suites and absent on other installations. Not in
  place of the check.

### 4. Stored data and wire

- Nothing stored. No fact. Config key `GIGADAT_WEBHOOK_SOURCE_IPS` (psp-gateway environment, shared
  `payments` manifest value, both overlays' `settings.env`). Wire: `/v1/webhooks/gigadat` may answer
  `403 forbidden`. Modules tool: one more named condition in a brand's real-money check and status.

### 5. Tests

| Scenario (`features/payments/providers.feature`) | Bound | Level |
|---|---|---|
| a webhook from outside … is refused so that it is sent again, and moves nothing (`:101-105`) | psp-gateway `ProvidersFeatures.scala` | bound feature; the step sends `X-Forwarded-For` through `kit.request(…, headers)` |
| a webhook from inside … is applied (`:107-110`) | same | bound feature |
| a webhook … with no source addresses configured is admitted from any address (`:112-115`) | same | bound feature |
| an installation taking real money with an unsigned payment provider enabled and no source addresses may not take real money (`:117-121`) | see 7d | modules tool |

- Fails on today's code: "from outside … refused" (today 200 and applied), and the readiness
  scenario.
- The kit builds one `Settings` for the shared service; these scenarios need the list to differ per
  scenario. Make the list a value the kit can set (as `clockOffset` is), read by the endpoint
  through `Ctx`, or the three scenarios cannot share `SharedKit`.
- Unit: `CidrSuite` (grammar, /32 and /128 for bare addresses, IPv6, a bad entry);
  `SettingsSuite` (malformed → `Left` naming the variable; empty → off).
- Integration `it/WebhookSuite.scala`: a spoofed first `X-Forwarded-For` entry inside the list with
  a last entry outside it is refused (the test of "which address").
- Modules tool: `tools/modules/src/test/…/ReadinessSuite.scala` with a new fixture under
  `tests/fixtures/installations/` (fit, plus Gigadat's base URL and no addresses) → not fit, naming
  it; the same fixture with addresses → fit; "the gke overlay as written" unchanged.

### 6. Amends

- Spec 005: FR-010 (`specs/005-psp-gateway/spec.md:396-403`, "Gigadat none"), FR-011 (`:404-409`,
  "both are acknowledged"), Clarification (`:151-152`), the open product decision in Assumptions
  (`:630-632`, now settled for Gigadat by the original; Morphosis's stays open),
  `contracts/routes.md:40`, `research.md:298-305` (settings), `:466`, `:477`, `:555-557`.
- Spec 001 FR-040 (`specs/001-brands-and-projects/spec.md:638`): one more condition. Spec 021: the
  tool's readiness.

### 7. Risks and open decisions

- **7c. Does the installation's edge preserve the sender's address?** ankka's cloud overlay
  (`ankka/kustomization/overlays/cloud/loadbalancer.yaml`, `components/gateway/envoyproxy.yaml`) sets
  neither `externalTrafficPolicy: Local` nor PROXY protocol, and on GKE the gateway's service sits
  behind a Google load balancer with Cloud Armor. The peer Envoy sees may then be a node or the
  load balancer, and the client's address is an earlier `X-Forwarded-For` entry written by Google.
  If so, the last entry is never Gigadat's and a configured list refuses every real webhook. It
  fails closed and Gigadat retries, so no money moves wrongly, but no Gigadat deposit would credit.
  This cannot be settled by reading; it needs one request through the GKE edge with the headers
  logged. Options: (i) ship the last-entry rule and verify on GKE before any address is configured
  (recommended; the setting is empty until then); (ii) add a "trusted hops" count to FR-012's helper
  now. Recommendation: (i), and (ii) only if the GKE check shows a second hop.
- **7d. Where is the readiness scenario bound?** `providers.feature` is bound by psp-gateway's
  suite, which cannot run the modules tool (a separate build). Options: (i) move the scenario to
  `features/brands/manifest.feature` as a third row of the outline at `:27-35` ("that enables an
  unsigned payment provider with no source addresses" / "the payment provider's source addresses"),
  bound in `tools/modules/src/test/…/ManifestFeatures.scala:126-142` with a fixture (recommended);
  (ii) leave it in `providers.feature` and have psp-gateway's suite assert nothing real. Take (i);
  the spec's reference to the scenario moves with it.
- **7e. The vendor's agent does not run this check.** On a vendor-served installation the brand is
  applied by ankka-vendor's agent from installation facts; a casino-level setting is not one. Same
  class of gap as `erasure`, which already blocks real money through the vendor. Options: (i) accept
  for now and state it in the spec (recommended; eitheror's installation is applied with the tool);
  (ii) ask ankka-vendor for module-declared conditions. Not small if (ii).
- Whether Gigadat retries a `403` is the original's assumption, unverified here.
- Slightly bigger than "small" only through 7c.

---

## FR-004: a deposit captured over a limit

### 1. Verdict: REAL

- MODULES refuses and opens no case: `wallet/deposits/DepositWorkflow.scala:53-66` `checkRgStep`
  asks responsible gambling; any refusal sets status `refused` and `thenEnd`.
  `rg/profile/Checks.scala:56-57` `mayDeposit` is a pure check and `rg/api/Endpoints.scala:235-243`
  only answers. Cases are opened by an operator or a third party only
  (`rg/profile/ProfileEntity.scala:208-214,230-236`). Merchant treats `OVER_LIMIT` as final
  (`merchant/wallet/WalletClient.scala:37`), records `creditRefused` and pauses: the payment stays
  captured, credit refused, on the uncredited list.
- The automatic provider refund that earlier specs promise for this case
  (`specs/004-merchant/spec.md:474-483` FR-021; `specs/010-responsible-gambling/spec.md:414-419`
  FR-013, clarification `:106-109`) is not implemented anywhere: there is no refund call in
  merchant or psp-gateway. So today the money stays at the provider and nobody is told.
- ORIGINAL: `substrate/casino-service/…/DepositLimitChecker.scala:102-140` `recordPostCreditBreach`
  creates an RG case (`type=deposit_limit`, `status=pending_review`, `trigger=system`,
  `limit_value`, `limit_period`, `transaction_id`, notes "…review and refund"), called from
  `CasinoServiceMain.scala` (~`:560-580`) after the wallet is credited. It detects; it does not gate.

### 2. Decision

**The setting lives in responsible gambling's brand settings.**
`rg/settings/BrandSettingsEntity.scala`: `BrandSettings` gains
`capturedOverLimit: String = "credit"` (`"credit"` | `"refuse"`); `ChangeSettings` gains
`capturedOverLimit: Option[String]`, validated (`400 invalid_setting`). `PUT /settings`
(permission `config.brand`) and `GET /settings` (`rg/api/Endpoints.scala:108-122`) carry it;
`rg/facts/Facts.scala:51-59` `settingsAudit` already writes a before/after record naming the
operator for each changed field, so the audit needs only the new field. "Chosen neither" is the
default, `credit`.

**The check stays pure and carries the policy.** `/may-deposit`'s `over_limit` answer gains
`captured: "credit" | "refuse"`. Wallet `api/ResponsibleGambling.scala`: `RgDecision` and
`RgAnswer.OverLimit` gain it; absent reads as `credit`. `players`' pre-provider check
(`services/players/…/api/DepositRoutes.scala:47-61,97`) passes on only its named figures, so the
field does not reach the player, and the player is still refused before the provider whatever the
setting.

**The wallet's deposit flow decides and asks for the case.** `wallet/deposits/DepositWorkflow.scala`:

- Allowed → credit, as today.
- OverLimit, `credit` → record the breach (period, limit, used) in the flow state, credit, then a
  new `open-case` step.
- OverLimit, `refuse` → outcome `refused` with `OVER_LIMIT` as today, then `open-case` (not
  `thenEnd`).
- Unavailable → unchanged (refused `RG_UNAVAILABLE`, re-checked on the next arrival, `:45-51`).
- `open-case` calls a new route on responsible gambling and is retried durably with backoff (pause
  and failover, as merchant's `credit-wait`). The deposit's outcome is already in the flow state
  before this step, so merchant's poll is answered without waiting for the case.

`DepositFlow` gains optional fields for the breach and the case's progress.

**Responsible gambling opens the case, once per payment.** New route
`POST /v1/casino/brands/{brand}/rg/deposit-cases`, `Routes.serviceOf("wallet")`: `playerId`,
`paymentId`, `currency`, `amount`, `reason` (`over_limit` | `cooling_off` | `excluded`),
`credited`, and for a limit `period`, `limit`, `used`. `ProfileEntity.openDepositCase`: the case id
is derived from the payment id (`UUID.nameUUIDFromBytes("deposit-case/<paymentId>")`; case ids are
path segments, so not the raw payment id). If the profile already holds that case it is replied
and nothing is persisted; otherwise `CaseOpened` with `caseType = deposit_limit`,
`trigger = system`, `Actor.System`, status `open` (the original's `pending_review` is `open` here,
spec 010 FR-026 `:482-487`). `rg/profile/Model.scala:34-59` `RgCase` gains optional `paymentId`,
`amount`, `currency`, `credited` (`limitValue` and `period` exist). `CasesView` and the case's
render carry them; `Facts.scala:33-36` `rg_case_opened` is published as for any case.

**A credited deposit counts toward the limit.** It is an ordinary `DepositConfirmed`, and
`wallet/entity/WalletState.scala:90-92,122` sums recent deposits for the next check. No change.

**Merchant: unchanged.** With `refuse` the wallet answers `409 OVER_LIMIT` as today: the payment
stays captured, credit refused, listed uncredited, and an operator's retry gets the same answer.
With `credit` it answers `200`.

**Backoffice.** `services/backoffice/src/web/areas/configuration/protection-settings.tsx` gains one
choice (credit / refuse) saved through the existing `rg.putSettings` under `config.brand`;
`src/server/routes.ts:198-199` passes the field; the case list and detail show the payment, the
amount and whether it was credited; `src/shared/messages/en.ts` gains the labels.

### 3. Rationale and alternatives

- The setting sits where the route, permission, screen and audit already exist.
- Alternative, the setting in the wallet's `BrandConfigEntity` (`wallet/config/…`, a KV entity
  written by `PUT /wallet-config/turnover`): rejected; it needs its own audit path and screen, and
  it is a protection policy.
- Alternative, responsible gambling opens the case inside `/may-deposit` when given a payment id:
  one call fewer, but the check stops being pure, `players` calls the same route before the
  provider, and a lost answer can leave a case saying "credited" for a deposit the wallet then did
  not credit. Rejected.
- Alternative, merchant opens the case on a final refusal: rejected; merchant does not learn of a
  credited breach, and `payments` is a shared project with no grant on a brand's RG.

### 4. Stored data and wire

- RG: `BrandSettings.capturedOverLimit` (state) and `SettingsChanged` (event) gain an optional
  field with a default; `RgCase` gains four optional fields; `CaseOpened` unchanged in shape. Old
  journals read through `RgCodecs` (absent → default).
- Wallet: `DepositFlow` (workflow state) gains optional fields; `RgDecision` wire gains `captured`.
- Routes: new `POST …/rg/deposit-cases` (service, wallet only); `PUT/GET …/rg/settings` gain
  `capturedOverLimit`; `/may-deposit` answer gains `captured`. The core module's grants
  (`modules/core/module.json`) must admit wallet → responsible-gambling on the new route if grants
  are per route there.
- Facts: `rg_case_opened` for the new cases (existing family; optional `paymentId` if the contract's
  fact is to name the payment, which the scenario "naming the payment" is satisfied without, since
  it reads the case). Audit record for the setting (existing family).
- No config key, no brand value: the setting is operator data, not a manifest value.

### 5. Tests

| Scenario (`features/responsible-gambling/deposits.feature`) | Bound | Level |
|---|---|---|
| a deposit refused for a limit is recorded captured and not credited … (`:58-63`, gains the brand Given) | `services/responsible-gambling/src/test/…/features/DepositsFeatures.scala` (wallet's side through `it/Callers.scala`) | bound feature |
| … on a brand that credits it is credited and opens a deposit limit case (`:65-70`) | same | bound feature |
| … on a brand that refuses it is not credited and opens a deposit limit case (`:72-77`) | same | bound feature |
| a brand that has chosen neither credits … and opens the case (`:79-84`) | same | bound feature |
| the same captured deposit … arriving again credits nothing more and opens no second case (`:86-90`) | same | bound feature |
| `features/backoffice/configuration.feature:22-26` an operator chooses … and the choice is audited | `services/backoffice/tests/features/steps/configuration.steps.ts` | playwright over the doubles |

- Fail on today's code: every row (no case is ever opened by the system; no setting exists).
- The RG feature kit emulates the wallet, so "the deposit is credited" there proves only RG's
  answer. The real decision is the wallet's and is tested in
  `services/wallet/src/test/…/it/ResponsibleGamblingItSuite.scala` against a fake RG: `credit`
  credits and asks for one case; `refuse` credits nothing and asks for one case; the same payment
  again asks for none and credits nothing more; the case call failing is retried and the deposit's
  answer is not held up; `captured` absent credits. All fail today.
- Unit: RG `ProfileEntitySuite` (the same payment twice is one case; system actor; fields),
  `BrandSettings` suite (validation, default), `Checks` unchanged.

### 6. Amends

- Spec 010: FR-013 (`specs/010-responsible-gambling/spec.md:414-419`, clarification `:106-109`:
  "refunded automatically" → the brand's setting, always a case, refunded by an operator at the
  provider); FR-026 (`:482-487`, a case opened by the system); `contracts/routes.md:47` (settings),
  `:74` (`/may-deposit` answer), plus the new route.
- Spec 004: FR-021 (`specs/004-merchant/spec.md:474-483`, "refund it through the provider without
  an operator"); `contracts/wallet.md:19-20,29`.
- Spec 002: FR-022 (`specs/002-wallet/spec.md:559`), `contracts/routes.md:74,103`,
  `contracts/wire.md:89`.
- Spec 030: `contracts/roles.md:51` (protection settings already under `config.brand`; the screen's
  fields).

### 7. Risks and open decisions

- **7f. What does the payment read show for a captured, not credited deposit?** Today `COMPLETED`
  with no sign of the refusal, so a player whose deposit was refused sees success and no balance.
  The spec says "the payment ends refused". Options: (i) leave the status and add `credit:
  "refused"` and its reason to the read, the SDK showing "not credited, contact support"
  (recommended: the provider did capture, and the status vocabulary is the original's); (ii) a new
  status `REFUSED`, which touches every consumer of the status. Either is more than this FR's
  "small"; (i) is a field.
- **7g. Is the missing automatic refund accepted?** Earlier specs promised it and it was never
  built. This plan replaces the promise with "a case, for an operator to refund at the provider".
  If an automatic refund is still wanted, it is a separate spec (a refund port on every adapter).
  Recommendation: amend the text as above; no refund code here.
- The case can lag the credit by the retry interval when RG is briefly unreachable after the check;
  it is not lost (durable step).
- Size: medium. Three services and the backoffice.

---

## FR-017: a deposit captured for a player on a break or self-excluded

### 1. Verdict: REAL (as a new requirement; the refusal already exists, the case does not)

- MODULES refuses and credits nothing: `rg/profile/Checks.scala:56-57` gates on excluded, then
  cooling off, before limits; the wallet ends the flow `refused` (`EXCLUDED` / `COOLING_OFF`,
  `wallet/api/ResponsibleGambling.scala:93-102`); merchant records the final refusal. No case is
  opened and no refund is made (as FR-004).
- ORIGINAL: credits. The notify/deposit path credits the wallet, then `RgGate.restriction` returns
  `account_restricted`, and no case is opened for it. Keeping the refusal and adding the case is a
  declared change from the original (the spec lists it).

### 2. Decision

- Same mechanism as FR-004. In the wallet's flow, Excluded and CoolingOff → outcome `refused` with
  today's codes, whatever the brand's setting (the `captured` policy is on the `over_limit` answer
  only, so it cannot apply), then the `open-case` step with `reason = excluded | cooling_off`,
  `credited = false`.
- `ProfileEntity.openDepositCase` opens one case per payment by the same derived id.
- The case's type: see 7h. It must not be `self_exclusion` or `cool_off`: those types carry a
  lifecycle (`closesAt`, `permanent`), engagement reacts to `rg_case_opened` of type `cool_off`
  (`services/engagement/…/events/Events.scala:40`) and keeps open cases as suppression state
  (`profile/Profile.scala:82`), and reporting counts them (`reads/Compliance.scala:40`).

### 3. Rationale and alternatives

- One step and one route serve both requirements; the gate order (exclusion before limits) already
  guarantees an excluded player over a limit gets this case, not FR-004's.
- Alternative, a note on the player's existing break or exclusion case instead of a new case:
  rejected; a note is not a queue item, and the spec asks for a case naming the payment.

### 4. Stored data and wire

- As FR-004 (the same optional `RgCase` fields, the same route and flow fields). One more value in
  `RgCase.Types` if 7h is decided as recommended; `rg/profile/ProfileEntity.scala:319-332` `History`
  gains its wording. No new fact family, config key or manifest value.

### 5. Tests

| Scenario | Bound | Level |
|---|---|---|
| `features/responsible-gambling/deposits.feature:92-102` a captured deposit for a player on a break or self-excluded is not credited whatever the brand chose, and opens a case naming the payment (outline) | RG `features/DepositsFeatures.scala` | bound feature |

- Fails on today's code: both rows (no case).
- Wallet `it/ResponsibleGamblingItSuite.scala`: excluded and cooling-off with a fake RG whose
  `over_limit` policy is `credit` credit nothing and ask for one case; a repeat asks for none.
- RG `ProfileEntitySuite`: the case's type and fields; engagement's suite: the new type sends
  nothing and suppresses nothing (a regression guard for the reason in section 2).

### 6. Amends

- Spec 010 FR-013 and FR-026 (`RgCase.Types`, `specs/010-responsible-gambling/spec.md:482-487`),
  `contracts/routes.md:44` (`invalid_case_type` list for operator-opened cases: decide whether an
  operator may open the new type; recommend not). Spec 004 FR-021, spec 002 `contracts/wire.md:89`
  as FR-004. Spec 030: the backoffice's case types (`src/web/areas/protection/rg.ts:59`).

### 7. Risks and open decisions

- **7h. What type is the case?** The spec says only "a case". Options: (i) a new type,
  `deposit_refused` (recommended: it says what happened, and no consumer reacts to an unknown
  type); (ii) `account_block`, an existing word with a different meaning; (iii) `self_exclusion` /
  `cool_off`, which is unsafe for the reasons in section 2; (iv) `deposit_limit` with a reason
  field, which mislabels it in compliance reporting. A new type amends spec 010 FR-026, the
  glossary, the backoffice's `CaseTypes` and label, and `tests/a11y/seed.json` if the seed lists
  types.
- A superseding capture (FR-002) for a player who has since gone on a break lands here: refused,
  one case. Intended; covered by one wallet integration test.
- Size: small once FR-004 is built.

---

## Refuted or corrected findings

- Abandon in MODULES does not publish `payment.failed` and does not send the player "deposit
  failed": it publishes `payment.abandoned`, which engagement ignores. The money defect stands.
- Gigadat: the drift understates it. `transaction` is not even collected from the query string.
- FR-004: the drift's "refused, to be refunded" is half true. The refund the specs describe does not
  exist in the code.
- The original's fact retraction on a superseding capture has no counterpart to port.

## Files the build is expected to touch

**merchant** (`services/merchant/`)
- `src/main/scala/io/eitheror/casino/merchant/payments/Payment.scala`, `PaymentRead.scala`,
  `PaymentsView.scala`
- `…/cashier/Commands.scala`
- `…/deposits/DepositWorkflow.scala`, `OutcomeReporter.scala`
- `…/api/CaptureRoutes.scala` (and `BackofficeRoutes.scala` if the row shows the superseded outcome)
- `src/test/…/features/DepositsFeatures.scala`, `it/DepositWorkflowSuite.scala`,
  `payments/PaymentSuite.scala`, `OutcomeReporterSuite.scala`, `port/Parity.scala`

**ingest** (`services/ingest/`)
- `src/main/scala/io/eitheror/casino/ingest/api/Described.scala`, `openapi.player.json` (generated)

**player SDK and site**
- `sdk/player/src/core/shapes.ts` (generated), `sdk/player/src/testing/doubles.ts`,
  `sdk/player/tests/unit/deposit.test.ts`, `tests/features/deposit.steps.ts`,
  `tests/contract/clients.test.ts`; `features/player-site/deposit.feature` if its wording names the
  failed outcome

**psp-gateway** (`services/psp-gateway/`)
- `src/main/scala/io/eitheror/casino/pspgateway/Settings.scala`, new `Cidr.scala`,
  `api/WebhooksEndpoint.scala`, `providers/gigadat/Gigadat.scala`
- `src/test/…/SettingsSuite.scala`, new `CidrSuite.scala`, `providers/GigadatSuite.scala`,
  `features/ProvidersFeatures.scala`, `features/WithdrawalPaymentsFeatures.scala`,
  `it/WebhookSuite.scala`, `it/Kit.scala`
- `tests/stubs/gigadat/provider.go`, `tests/stubs/gigadat/README.md`

**installation and shared projects**
- `shared/payments/manifest.json`, `tests/fixtures/manifests/shared-payments.json`
- `installation/overlays/gke/settings.env`, `installation/overlays/dev-kind/settings.env`,
  `installation/README.md`

**modules tool** (`tools/modules/`)
- `src/main/scala/io/eitheror/casino/modules/Readiness.scala` (and `Installation` if it does not
  already expose the overlay's settings)
- `src/test/…/ReadinessSuite.scala`, `ManifestFeatures.scala`; a new fixture under
  `tests/fixtures/installations/`

**wallet** (`services/wallet/`)
- `src/main/scala/io/eitheror/casino/wallet/deposits/DepositWorkflow.scala` (and `DepositFlow`),
  `api/ResponsibleGambling.scala`
- `src/test/…/it/ResponsibleGamblingItSuite.scala`, `features/DepositsFeatures.scala`, the fake RG
  of its kit

**responsible-gambling** (`services/responsible-gambling/`)
- `src/main/scala/io/eitheror/casino/rg/settings/BrandSettingsEntity.scala`,
  `profile/Model.scala`, `profile/ProfileEntity.scala`, `cases/CasesView.scala`,
  `api/Endpoints.scala`, `facts/Facts.scala`
- `src/test/…/features/DepositsFeatures.scala`, `it/Callers.scala`, `ProfileEntitySuite`, the
  settings suite

**engagement** (`services/engagement/`)
- tests only: the new case type sends and suppresses nothing

**backoffice** (`services/backoffice/`)
- `src/web/areas/configuration/protection-settings.tsx`, `src/web/areas/protection/rg.ts` (types,
  case fields), `src/server/routes.ts`, `src/shared/messages/en.ts`
- `tests/features/steps/configuration.steps.ts`, `compliance.steps.ts`, `tests/a11y/seed.json`

**modules**
- `modules/core/module.json` if the wallet → responsible-gambling grant is listed per route

**features, specs, glossary**
- `features/payments/deposits.feature`, `providers.feature`, `withdrawal-payments.feature` (already
  written; `providers.feature:117-121` moves per 7d), `features/brands/manifest.feature`,
  `features/responsible-gambling/deposits.feature`, `features/backoffice/configuration.feature`
- `GLOSSARY.md` (the new case type; source addresses)
- Amendment notes in `specs/001-brands-and-projects/spec.md`, `specs/002-wallet/` (spec,
  `contracts/routes.md`, `contracts/wire.md`), `specs/004-merchant/` (spec, `contracts/commands.md`,
  `facts.md`, `wallet.md`, `recording.md`, `data-model.md`), `specs/005-psp-gateway/` (spec,
  `contracts/routes.md`, `research.md`), `specs/006-ingest/spec.md`,
  `specs/010-responsible-gambling/` (spec, `contracts/routes.md`), `specs/030-backoffice/contracts/`

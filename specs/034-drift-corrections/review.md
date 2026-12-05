# Review: spec 034, drift corrections, money and security (origin/main...HEAD, 82 commits)

**Verdict:** Approve with comments. Nothing blocks. The four should-fix items on the money paths (the deposit case's retry, the late capture on a pre-change workflow, the apply order, the tool's address grammar) are expected before merge or answered with a reason. The rest are optional.

**What it does:** It makes 17 corrections, found by comparing the modules with the original at `3eac7e33a`, that would mishandle money or security on a live brand:
- **Deposits:** an abandon no longer ends a deposit, and a late capture supersedes a failure or expiry. Gigadat's webhook reads `transaction`, and is refused from outside the configured source addresses. A captured deposit over a limit follows a per-brand credit-or-refuse setting and always opens a case.
- **Free rounds:** a win with no bet is counted to the session's reward. ST8's `finished` is a status. A partly played reward is finalised five minutes after the provider says finished, and a payment clock pays an interrupted finalisation.
- **Wagering:** a bet carries a contribution kind rather than ST8's raw category.
- **Access:** every service route names its callers (`Routes.service()` is deleted, and a source scan holds the rule). The caller's address is the last forwarded entry (`contract.http.CallerAddress`).
- **Realms:** the operators' realm locks out guessers and keeps sign-in events for ninety days.
- **Players:** `players` serves game-provider the profile and recently-played routes it was always refused.

**Should it exist:** Yes. Each correction has a verified finding in research.md (FR-015). The two that have no commit in the original (callers named per route, and the interrupted finalisation) close real holes. Cross-checking the slice reviews against the spec and the decisions turned up no scope beyond what spec.md, plan.md and research.md (R1 to R18, F1, F2) describe.

**Read:**
- **Read by this reviewer, in full or every hunk:**
  - the contract: `Routes.scala`, the new `CallerAddress.scala`, `ServiceRouteScan.scala`, `CallerAddressSuite`, the `AccessFeatures` diff;
  - the ACL change in every service named in contracts/callers.md: wallet `ServiceEndpoint`/`WalletService`, players `Endpoints`, responsible-gambling `Endpoints`, kyc, payouts, rewards, engagement, attribution, support-agent, exchange, merchant `/status`, game-provider `BrandsEndpoint`;
  - the players address sites (`Settings`, `RegistrationRoutes`, `SessionRoutes`, `DepositRoutes`, `GeoEndpoint`);
  - ingest `Shape`, attribution `TrackEndpoint`;
  - the modules tool (`Readiness`, `Realm`, `Values`, `BrandCommands`, `Main`);
  - `brands/_realm/*`, `modules/core/module.json`, the shared manifests, the overlays, `installation/README.md`, `contract/keys.md`, `CLAUDE.md`.
- **Read with the slice reviews' help:** three slices were read by forks of this reviewer, each with the spec and this checklist. Their findings were then confirmed in the code where they are reported here:
  1. merchant, ingest, the SDK's deposit code and psp-gateway;
  2. the wallet's deposit flow, responsible gambling's cases and settings, and the backoffice;
  3. rewards, game-provider, the simulator, `provider-core`, the house provider, and players' game-provider routes.
- **Opened outside the diff:**
  - the SDK site server's `visitorHeaders` and `passThrough.ts`, to confirm the player site forwards the *last* forwarded entry as `x-real-ip`, so believing it is sound;
  - every wallet client in the callers (rewards, payouts, exchange, game-provider, support-agent, players, backoffice);
  - `Installation.get`, `tests/fixtures/sample-service`;
  - merchant `CustomerFields`, wallet `Facts`, reporting `intake/Payment`;
  - rewards `Wiring`/`WalletStep`, game-provider `Round`;
  - responsible gambling `Checks.mayDeposit`;
  - ankka's `build/workflows.md` and `build/timers.md`.
- **Skimmed:** generated `shapes.ts`/`routes.ts` and `openapi.player.json`; the `drift/` TSVs (data); `a11y/seed.json`.
- **Not read:** some test bodies (rewards `FreeRoundsFeatures`, `ClientsSuite`, `FreeRoundsSuite`; simulator `WireSuite`, `EntitySuite`, `CatalogueFeatures`; players `SmokeSuite`, `GamesPlayedFeatures`; game-provider `ReadFeatures`, `RoundFeatures`), and the prose of the amendments to specs 001 to 030.

**Size:** 330 files, +10,922 -728 (hand-written by the summary's count). About 5,400 lines are docs and the `drift/` evidence; about 4,800 are Scala.
- This is far above the size a review can check line by line.
- The obvious split (contract and ACLs; deposits; free rounds; addresses and the realm) is the plan's own phase order.
- The tasks give a reason to keep it as one pull request: `Routes.service` cannot be deleted until every service has stopped using it.
- A split this review would accept: the contract with the ACL tasks (T004 to T009, T044 to T050) first, then US1, US2 with US3, and US5 with US6 as three follow-ups on it.

## Should fix

- `services/wallet/src/main/scala/io/eitheror/casino/wallet/deposits/DepositWorkflow.scala:98` — issue (non-blocking): `openCaseStep` treats every failure the same way.
  - **What happens:** `ResponsibleGambling.openDepositCase` returns a bare `Boolean`, so an exception, a 403 after an ACL slip, a 400 and a 404 from a responsible-gambling older than the route all look alike. The step pauses with backoff and asks again, forever, logging nothing.
  - **Why it matters:** the case is the only signal that a provider holds a player's money the wallet did not credit (R5: the automatic refund was never built). A permanent refusal therefore loops silently, which is the "found when the player complains" failure FR-004 exists to remove.
  - **Second gap:** `open-case` has no `stepRecovery` (line 60 sets one only for `credit`). Under ankka's default, a throw outside the client's `try`, or a step timeout, fails the workflow, and the case is never opened.
  - **Suggestion:**
    - return the status or reason from `openDepositCase`;
    - log a warning naming the payment id, the attempt and the status on each failure, and an error past some attempt count;
    - add `.stepRecovery(DepositWorkflow.openCase, RecoverStrategy.maxRetries(n))`, which is safe because responsible gambling replies with the existing case for a payment.
  Resolved: `openDepositCase` answers Opened / Refused(status) / Unanswered(reason); `open-case` logs a warning naming the payment, attempt and status on each failure and an error from attempt 10, still asking again with backoff; a throw or timeout goes to `case-fault` (maxRetries(2)), which pauses back into `open-case`, so the flow never fails (ResponsibleGamblingItSuite ×2, CaseFailureLogSuite), 00143b5a
- `services/merchant/src/main/scala/io/eitheror/casino/merchant/api/CaptureRoutes.scala:33` — issue (non-blocking): T013 deleted the early acknowledgement for an ended payment, so a late capture now always goes to `DepositWorkflow.capture`.
  - **Why it matters:** for a deposit whose workflow ended with `thenEnd` *before* this change, research R2 says the capture "is acknowledged and changes nothing, as today". The code no longer does that. What happens instead rests on ankka taking a command after `thenEnd`, which R2 declined to rely on: either the flow sticks at `Capturing` and every redelivery gets `503 OUTCOME_PENDING` (the gateway retries without end), or the route throws.
  - **Scope:** only test installations hold such workflows (no real-money brand ran on these modules).
  - **Suggestion:** keep the acknowledgement for a Failed or Expired payment whose flow is not paused in `failed`/`expired`. Otherwise, correct R2's consequence and say the 503 loop is accepted on test installations.
  Resolved: R2's consequence corrected to what the code does: a late capture of a deposit whose workflow ended before 034 is answered `503` and redelivered until the gateway gives up; accepted because such deposits exist only on test installations, rather than keeping a second path, abf2fb2f
- `specs/034-drift-corrections/quickstart.md` — todo: state that responsible-gambling is applied before, or with, the wallet, as R8 states for rewards before game-provider.
  - **Why it matters:** a new wallet against an old responsible-gambling reads the absent `captured` as `credit`, so a captured deposit over the limit that was refused yesterday is now credited. Its case then gets a 404 and retries silently (the first item).
  - **Suggestion:** one line in the quickstart and in the pull request description, beside the rewards ordering note.
  Resolved: the quickstart's *Applying to a brand: the order* states responsible-gambling before or with the wallet, beside rewards before game-provider; the pull request says it too, abf2fb2f
- `tools/modules/src/main/scala/io/eitheror/casino/modules/Readiness.scala:200` — issue (non-blocking): the tool's grammar for `GIGADAT_WEBHOOK_SOURCE_IPS` is a second, looser implementation of psp-gateway's `Cidr.parse`.
  - **The difference:**
    - the tool accepts IPv4 octets with leading zeros (`010.0.0.1`), which `Cidr.address` refuses;
    - the tool accepts an IPv4-mapped IPv6 range with a prefix above 32 (`::ffff:203.0.113.0/120`), which `Cidr.parse` reads as 4 bytes and refuses.
  - **Why it matters:** the tool can report the installation ready for real money while the gateway refuses to start on the same value. Both fail closed, but the readiness check exists to catch exactly this before an apply.
  - **Suggestion:** move `Cidr` into the contract (both builds already depend on it), and have `sourceAddresses` call `Cidr.parseList`. If it stays local, give the tool's suite the same malformed cases as `CidrSuite`.
  Resolved: `Cidr` moved into the contract (`contract.http.Cidr`, its suite with it); psp-gateway and the tool's `sourceAddresses` read the list by it, and `ReadinessSuite` refuses `010.0.0.1` and `::ffff:203.0.113.0/120`, 62a047a3
- `services/rewards/src/main/scala/io/eitheror/casino/rewards/reward/Clocks.scala:217` — issue (non-blocking): `askProvider` bounds the provider call, but not `Reward.providerFinished.invoke`.
  - **Why it matters:** if the entity call throws, the recurring timer is retried with backoff for the same due time. That contradicts R9's "always answers done" and the doc comment at `:185-189`.
  - **Suggestion:** wrap the entity call in `Try` and log, as the payment start beside it already is. The next run two minutes later is the retry.
  Resolved: `ClockTimer.answered` wraps `Reward.providerFinished` in `Try` and logs, as the payment start, so the provider's clock always answers done (ClocksSuite), a39465e3
- `services/rewards/src/test/scala/io/eitheror/casino/rewards/it/ClockSuite.scala` — issue (non-blocking): the "unwired" and `stoppingFirst` cases overwrite the global `@volatile var WalletSteps.current` and never restore it in a `finally` or fixture.
  - **Why it matters:** one failed assertion between `unwired` and `Wiring.install()` leaves every later test in the JVM unwired, and the failure shows up in the wrong test.
  - **Suggestion:** restore the wired value in `afterEach`.
  Resolved: `ClockSuite.afterEach` calls `Wiring.install()`, so no case leaves `WalletSteps.current` unwired for later tests, d59a9a19

## Nits

- `contract/src/main/scala/io/eitheror/casino/contract/access/Routes.scala:326` — nitpick (non-blocking): the old doc comment of `serviceNamed` ("It admits exactly whom `service` admits — another service of `project` …") was left in place directly above the new one. It describes the deleted behaviour. Delete it.
  Resolved: the stale comment is gone; `serviceNamed`'s doc carries what remained true of it, f43f5449
- `contract/src/test/scala/io/eitheror/casino/contract/steps/AccessFeatures.scala:95` — nitpick (non-blocking): "a service route nothing calls admits no part of the brand" binds the route as the literal `Acl.DenyAll` and then checks that `DenyAll` refuses everyone. That cannot fail, and it checks no route a service declares. The real hold is the scan plus each `noCaller` group. Bind it to one real uncalled route instead, for example the wallet's `noCaller` group through `RouteFeatures`, or say in the step's comment that it states the convention.
  Resolved: the step's comment says it states the convention and where the routes that follow it are held (the wallet's RouteFeatures, each kit, the scan), f43f5449
- `contract/src/main/scala/io/eitheror/casino/contract/access/Routes.scala:338` — nitpick (non-blocking): `serviceOf` and `granted` refuse a name that is no module's service, but `serviceNamed` does not check its names (the comment says why: the house provider's games). The wallet's `serviceNamed(ownProject, Set("exchange"), …)` therefore gets no check against a typo. A `serviceNamed` that checks, beside an unchecked one for the house provider, would close it.
  Left: nit (the wallet's one `serviceNamed` call names `exchange`, which its `CallersItSuite` and `AccountsFeaturesItSuite` exercise; a checked variant is worth adding with the next caller)
- `services/players/src/main/scala/io/eitheror/casino/players/api/GameSessionRoutes.scala:102` — nitpick (non-blocking): the 204 is built as `Respond(JsonBody(Array.emptyByteArray), 204, …)`, so it carries a JSON content type with no body. Use a bodiless response if the http package has one.
  Left: nit (the same empty-body 204 is how `players` answers its other 204s, `OperatorStatusRoutes.scala:517`; worth changing for all at once)
- `services/rewards/src/test/scala/io/eitheror/casino/rewards/it/ClockSuite.scala` — nitpick (non-blocking): the cadence case (`asked >= 2 && asked <= 6` over five real periods) and `paidOnce`'s `Thread.sleep(2000)` rely on wall-clock time. The same pattern is in merchant `DepositWorkflowSuite:174` and psp-gateway `WebhookSuite`'s `untouched`: absence is asserted after a fixed sleep. Where the kit has `advance`, read due times instead, or wait for a positive marker before asserting absence.
  Left: nit (wall-clock waits in three suites; none has failed in this build's runs)
- `services/psp-gateway/src/test/scala/io/eitheror/casino/pspgateway/it/WebhookSuite.scala` — nitpick (non-blocking): the logback `ListAppender` attached for `logged` is never detached. Detach it in `afterAll`.
  Resolved: the appender is detached in `afterAll`, 62a047a3
- `services/responsible-gambling/src/main/scala/io/eitheror/casino/rg/profile/ProfileEntity.scala:357` — nitpick (non-blocking): `c.paymentId.get` is guarded by an `isDefined` in the case guard. A pattern on `Some(p)` says the same thing without the partial accessor.
  Resolved: matches `(RgCase.DepositLimit, Some(payment))`, ead85ca1
- `services/ingest/src/main/scala/io/eitheror/casino/ingest/shape/Shape.scala:30` — nitpick (non-blocking): `Project = "payments"` is hard-coded, while psp-gateway passes `settings.project`. It is harmless (`payments` has no `player-site`), but take it from settings, or comment that it is deliberate.
  Resolved: a comment says why the project is fixed (`payments` runs no `player-site`, and ingest believes `X-Real-IP` from no forwarder), 24eca4de
- `features/payments/cashier.feature:169` — nitpick (non-blocking): the scenario says the customer address is the edge's "whatever the request claims". That holds for headers only: ingest now passes a body `customerIp` from the merchant-key holder, and merchant prefers it (`CustomerFields.scala:46`). That is right (the key holder is an authenticated server; it is how `players` carries the player's address), but the scenario should say "whatever the request's headers claim", or name the exception.
  Resolved: the scenario now reads "whatever the request's headers claim", its references renamed, 24eca4de

## Questions

- `services/rewards/src/main/scala/io/eitheror/casino/rewards/reward/Reward.scala:259` — question: `providerSince` is taken from any `ProviderStatusRecorded`, including the one `FreeRounds.pollStep` records at create or poll (`steps/FreeRounds.scala:154-156`).
  - **The case:** the provider reports `finished` before any round is counted. The first counted round arms `Clock.Provider`, which reads the old `since`, and the reward is finalised at once, without the five minutes FR-007 relies on to let rounds land.
  - **Effect:** no money is lost (rounds pay as late rounds), but the reward is paid in pieces.
  - **What would settle it:** a decision on whether grace runs from the first sighting while partly played. If so, `Settlement.finished` should ignore a `since` from before the first counted round.
  Resolved: grace runs from the first sighting while partly played (FR-007): the first counted round clears `providerSince`, so a `finished` recorded by a poll before any play starts no grace (RewardSuite), b5a60ace
- `services/rewards/src/main/scala/io/eitheror/casino/rewards/reward/Clocks.scala:197` — question: a recurring `Clock.Provider` timer found idle deletes itself inside its own handler and then answers `done`. Does ankka's sweeper then write the next due time back over the deleted row? `build/timers.md` does not say, and no test covers it. A kit case would settle it: a timer set for a reward that ended by another path should not exist after one run.
  Answered: it does not come back: ankka's sweeper only updates the row it read and never re-inserts it (`TimerStore.advance`, ankka `TimerSweeper.scala:417`); a `ClockSuite` kit case shows the clock absent after one run and two periods later, 183a18da
- `services/game-provider/src/main/scala/io/eitheror/casino/gameprovider/rounds/Round.scala:111` — question (the code is unchanged, but the simulator's new trailing zero `free_credit` now reaches it): the trailing credit publishes a second `round_settled` for the same round. Rewards dedups by round id. Does reporting count rounds from `round_settled`? If it does, every winning free round now counts twice. Settle it by checking reporting's consumer, and if it counts, publish only on a tagged round's first credit.
  Resolved: no consumer sums rounds (reporting's RoundCheck, players, public-api and rewards keep one row per round), but the trailing zero credit re-settled a won round as `loss`, overwriting the win in reporting's dispute report and players' rounds and adding a second activity line; a zero credit on a settled round now publishes nothing (RoundSuite), 2be4b2ce
- `services/merchant/src/main/scala/io/eitheror/casino/merchant/deposits/OutcomeReporter.scala:26` — question: when a capture supersedes a failure, `payment.failed` or `payment.expired` has already reached the brand from merchant, and `payment.captured` comes from the wallet. Reporting keeps the last outcome it applied (`reporting/intake/Payment.scala:93-97`). Is the order per payment guaranteed across the two sources? If it is not, a late failure overwrites the capture in reporting. Settle it by ranking captured above failed and expired in reporting's intake, or by recording the reason it cannot happen.
  Resolved: the order is not guaranteed (separate wallet publishers; merchant's reporter retries), so reporting's `Payments.apply` ranks captured above failed, expired and abandoned, in the entity and the payments view; day totals count the capture itself (PaymentSuite), 90381213
- `services/responsible-gambling/src/main/scala/io/eitheror/casino/rg/api/Endpoints.scala:296` — question: `may-play`'s `dailyDepositLimits` (F1) reads `state.limits`. Is a pending increase whose time has passed always folded into `limits` by then? If it is not, the band follows the old limit. The band is advisory, so this is low.
  Answered: no: a pending change is folded into `limits` only when its timer fires, so `limits` can briefly hold the old value; may-play reads the same `state.limits` as may-deposit (`Checks.scala:57`), so the band and the check agree, and only loosening is staged (`Limits.scala:57-58`), so the lag keeps the stricter limit. Left as is: reading pending changes at `now` would change spec 010 FR-005 for both checks.
- `services/wallet/src/main/scala/io/eitheror/casino/wallet/api/ServiceEndpoint.scala:251` — thought: the wallet's `GET …/balance` now admits game-provider and support-agent only. rewards' client still has a `balance` read (`rewards/clients/Wallet.scala:149`), which nothing calls today. If anything starts calling it, it is refused. Delete the dead method, or name rewards on the route when it gains a caller.
  Resolved: rewards' dead `Wallet.balance` read and its test double are deleted; spec 011's routes contract amended, 2287db31

## Praise

- `contract/src/main/scala/io/eitheror/casino/contract/http/CallerAddress.scala` — praise: one function replaces six hand-rolled header readers. The table in research R12 is the code, and `CallerAddressSuite` tests it row for row, including the forged first entry. The player site's `visitorHeaders` forwards the *last* entry, so believing its `x-real-ip` is sound end to end.
- `services/wallet/src/main/scala/io/eitheror/casino/wallet/api/ServiceEndpoint.scala:59` — praise: the per-group callers are named once, as vals at the top of the endpoint, and the uncalled routes say why they admit no one.
  - Cross-checked against every wallet client in the services, every path called is still admitted by its caller: game-provider (bets, wins, losses, rollbacks, provider credits, balance), rewards (awards, restricted funds, provider credits), payouts (holds, preview, release, confirm, reverse), exchange (reservations, settlements, accounts), support-agent (balance, transactions, preview) and players (deposit sums).
  - The backoffice's wallet calls go to the operator prefix.
- `services/merchant/src/main/scala/io/eitheror/casino/merchant/deposits/DepositWorkflow.scala` — praise: pausing a failed or expired deposit with no deadline is the cheap and safe answer to R2. T002 confirmed it holds nothing beyond the journal. A capture supersedes only failed and expired, never the reverse, and `DepositWorkflowSuite` covers the concurrent capture-and-fail race.
- `services/rewards/src/main/scala/io/eitheror/casino/rewards/reward/Clocks.scala` — praise: the payment clock is the repair and the direct call stays the fast path, under one claim key (`<reward>/<step>`), with no start-up sweep. `all` excludes `Payment`, with a comment saying exactly why.
- `services/game-provider/src/main/scala/io/eitheror/casino/gameprovider/rounds/Settlement.scala` — praise: `creditOnly` keys on "no debit recorded", not "no open bet", so a second win on a real-money round stays a provider credit. The distinction is documented and tested.
- `services/psp-gateway/src/main/scala/io/eitheror/casino/pspgateway/Cidr.scala` — praise: it refuses the whole list on one bad entry, never looks a name up, and rejects octets with leading zeros. `CidrSuite` covers each case.
- `tools/modules/src/main/scala/io/eitheror/casino/modules/Realm.scala` — praise: `protect` sends only the keys that differ. The partial `PUT` it relies on was probed on Keycloak 26.0.7 before it was written (T003). The player realm template already carries the lockout keys, so a second run changes nothing.

## Out of scope

- note: `tests/fixtures/sample-service/src/main/scala/io/eitheror/casino/sample/AccessEndpoint.scala:19` still calls `Routes.service()`, which this change deletes. The fixture pins `casino-contract 0.1.0-SNAPSHOT` and ankka 0.13, so it is already stale and builds only against an old contract, and `ServiceRouteScan` walks `services/` only. Suggested issue: bring the sample service (used by `tools/modules/src/it/AccessSuite`) to the current contract and name its callers.
- note: attribution's `/v1/track` takes a non-relaying caller's country from `settings.countryHeader`. Unless the edge sets that header (and overwrites a caller's), a direct caller can choose it. This predates the change, which made the header the only source for such callers. Suggested issue: confirm the edge sets the header, or drop it for `Caller.Gateway`.
- note: research.md's *Follow-ups* (players' export fan-out, merchant and psp-gateway admitting `players`/`payouts` by name in any project, the backoffice worklist path) are recorded for later specs and were not reviewed here.

## Checks applied

- **General checklist groups applied:** Correctness, Design and scope, Error handling, Concurrency and state (timers, workflows, the global `WalletSteps.current`), Security (ACLs, caller address, the webhook source check, the realm), Data and migrations (journaled `Payment`, `DepositFlow`, `RgCase`, `BrandSettings` and `FreeRoundsState` all gain optional or defaulted fields, and old journals are read in the suites), API and compatibility (described player routes regenerated, apply order), Tests, Observability, Documentation, Commit and PR hygiene.
- **Skipped:** Dependencies and build (no new dependency or plugin; one build version setting, `CASINO_VERSION`).
- **Language skills:**
  - `pr-review-scala`, applied in order: concurrency and actors, serialization, types and totality, error handling, tests, API. Collections and surface style were skimmed.
  - The TypeScript diff (248 lines: SDK deposit read, doubles, backoffice settings) was read against the general checklist only, without loading `pr-review-typescript`.
  - The Go change (the Gigadat stub's query parameter) was read as test code.
- **Project rules read:** `CLAUDE.md` (root and workspace), the constitution's principles as plan.md cites them, and spec 034's spec, plan, tasks and research, including *Found during implementation* F1 and F2. The `REVIEW.md` files in this repository are earlier reviews' reports, not checklists, and there is no `.claude/rules/`.
- **Commits** follow `type(034): …` throughout and carry the trailer. Several subjects run past 170 characters; that is a nit, and the repository's history accepts it.
- **Tests run:**
  - `sbt contract/testOnly *CallerAddressSuite *RoutesSuite *ServiceRouteScanSuite *AccessFeatures` under `CASINO_VERSION=0.2.0-034-SNAPSHOT`: 56 passed, 0 failed, 8 ignored (scenarios the feature bindings send to other suites).
  - The slice reviews ran rewards' `SettlementSuite`, `ClocksSuite` and `RewardSuite` (69 passed) and game-provider's `ContributionKindSuite`, `SettlementSuite` and `St8ProtocolSuite` (28 passed).
  - Not run: every integration suite (the Postgres kit and Docker), the backoffice and SDK vitest and playwright suites, `just features`, and the modules tool's suites. Each needs more time or a service the cheap-run rule excludes.

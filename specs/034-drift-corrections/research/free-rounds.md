# Plan research: free rounds and wagering (FR-005 to FR-010)

MODULES paths are relative to `~/Documents/projects/eitheror/ankka-modules` (branch `034-drift-corrections`).
ORIGINAL is `eitheror-platform` at `origin/main` (`263c32f1b`, 2026-12-04). `gp/` abbreviates
`services/game-provider/src/main/scala/io/eitheror/casino/gameprovider/`, `rw/` abbreviates
`services/rewards/src/main/scala/io/eitheror/casino/rewards/`. Nothing was built or run; every claim is from
reading.

Summary of verdicts: all six are REAL. Two spec statements need restating (FR-007's zero-played edge case,
FR-009's two shapes that the original's stand-in does not have). One recording must change in this build.

---

## FR-005: a win with no bet in a free-rounds game session

### 1. Verdict: REAL

A non-zero credit whose round has no debit, in a session whose ticket carries a grant, is paid by the wallet's
provider credit and never reaches the reward.

MODULES, end to end:
- `gp/api/callbacks/Callbacks.scala:227-236` `credit` builds the `BetJob` with `freeRoundsGrant = None` (the
  ticket's grant `t.freeRoundsGrant` is passed only by `debit`, line 222).
- `gp/rounds/BetWorkflow.scala:109-116`: no stake, so straight to the `wallet` step, `MoneyMoves.move`.
- `gp/rounds/MoneyMoves.scala:78-85` `credit` reads the round (new: `freeRoundsGrant = None`, `openBets` empty)
  and asks `Settlement.credit(openBets, key, amount, state.freeRoundsGrant.isDefined)`.
- `gp/rounds/Settlement.scala:21-23`: not tagged, no open bet, amount > 0 gives `WalletCall.ProviderCredit`.
- `MoneyMoves.scala:109-112` calls `wallet.providerCredit(… "credit with no open bet")`: real money (or the
  primary open record's restricted funds).
- `gp/rounds/Round.scala:110-117` settles the round with outcome `credit` and `freeRoundsGrant = None`, so
  `gp/facts/RoundFacts.scala:85` publishes `round_settled` with no grant, and
  `rw/consumers/RoundsConsumer.scala:39-42` reads no reward from it. The reward is not progressed.
- A round is tagged only at `MoneyMoves.scala:56-58` (a zero or `free_debit` debit).

ORIGINAL: `substrate/casino-st8-adapter/src/main/scala/io/eitheror/casino/st8/St8Routes.scala:1651-1700`
(commit `9f6c90ed6`, #697). Condition: `debitTxnIds.isEmpty && wtState.freeSpinsGrantRef.nonEmpty &&
amount.signum > 0`. It tags the round with the session's grant, creates the Round with the grant ref and real
stake 0, reads the balance, never calls the wallet; failing closed (an error makes ST8 retry). The condition
does not test the kind (`credit` or `free_credit`). A zero credit takes the earlier branch (`:1503-1516`) and
is not counted as a spin.

How rewards learns: unchanged. A tagged round's settlement is `RoundSettled.freeRoundsGrant` on `casino.rounds`
(`RoundFacts.fact`), which `RoundsConsumer` counts once per round id (`rw/reward/Settlement.scala:80-88`).

### 2. Decision

game-provider only.
- `Callbacks.credit` (`:234-235`): pass `t.freeRoundsGrant` in the job where it passes `None` today.
  `BetJob.freeRoundsGrant` exists already; no shape change.
- `Settlement` (pure) gains the decision:
  `def creditOnly(round: RoundState, amount: Long, sessionGrant: Option[String]): Option[String]` =
  the session's grant when `amount > 0`, the round is not tagged, and the round holds no debit answered `ok`
  (`transactions` has no `debit`, `free_debit`, `correction_debit` with `answer.status == "ok"`). "No debit" is
  the original's "no debit indexed for the round", not "no open bet": a second win on a real-money round whose
  bet is already settled must stay a provider credit (FR-014).
- `MoneyMoves.credit`: when `Settlement.creditOnly` names a grant, tag the round first exactly as `debit` does
  (`round(job.roundEntity).call(Round.tagFreeRounds).invoke(TagFreeRounds(Openings.catalogued(components,
  job.opening), grant))`), then plan with `freeRounds = true` (no wallet call), read the balance, record the
  credit. `Round.closing` then settles it `win` with the grant on the summary, with no further change
  (`Round.scala:113`), and `realStakeAndWin` gives 0 and 0 (no movement), as the original stamps.
- Safe to repeat: the tag is idempotent (`Round.tagFreeRounds`, `:52`), a re-run step finds the round tagged, and
  the provider's retry is answered from the bet workflow.

### 3. Rationale and alternatives

- The original's rule, in the place the existing rule for a tagged round lives; rewards needs nothing.
- Alternative, decide in `Callbacks.credit` (endpoint): rejected, the workflow's `wallet` step is where the round
  is read and money decided (research R18 of spec 003), and the endpoint must stay repeat-safe without state.
- Alternative, restrict to kind `free_credit`: rejected, the original does not, and its comment names
  `free_credit` only as what ST8 was seen to send.

### 4. Stored data and wire

None. `BetJob` (stored in the bet workflow's state) already has `freeRoundsGrant`; credits now fill it. No new
event: `FreeRoundsTagged` and `RoundOpened` (with the grant) are existing events. `round_settled` gains no field.

### 5. Tests

- `features/game-provider/rounds.feature`: *a credit with no debit in its round, in a game session opened with
  free rounds, is counted to the free rounds and credits no real balance*. Bound in
  `services/game-provider/src/test/scala/.../features/RoundFeatures.scala` (bound features over the kit and
  `FakeWallet`): the published `round_settled` names the grant with the win; `FakeWallet` saw no
  provider-credit. **This fails today** (the fake wallet is asked for a provider credit).
- Unit, `rounds/SettlementSuite`: `creditOnly` for: untagged new round with a session grant (grant); zero
  amount (none); no session grant (none); a round with a settled debit (none); a round already tagged (none).
  Mirrors the original's `St8FreeSpinsRoundCreditSpec` three cases (`:602`, `:631`, `:650`).
- Unit, `rounds/RoundSuite`: a credit recorded on a round tagged with no debit settles `win`, stake 0, real
  parts 0.

### 6. Amends

Spec 003 FR-014 (`specs/003-game-provider/spec.md:534-540`): add "a positive credit on a round with no debit,
in a session whose ticket carries a free-rounds grant, tags the round with that grant and is not credited".
FR-013 (`:531-533`) is unchanged in rule; note that the tag has a second writer.
`specs/003-game-provider/contracts/callbacks.md` credit table: a row for it.

### 7. Risks and open decisions

- A provider's promotional credit (a prize drop with no debit, kind `credit`) in a session launched with a grant
  is counted to the grant as one round. The original accepts this. No decision needed unless Trevor wants the
  kind tested; recommendation: keep the original's condition.
- Edge case of the spec (reward already finalised): holds with no change, `Settlement.round` answers `Late`
  and the win is paid under `<reward>/late/<round>`. A revoked, cancelled or forfeited reward drops it
  (`Skip.NotLive`), as the original's revoked guard.

---

## FR-006: `finished` is distinguished from processing

### 1. Verdict: REAL

- MODULES: `gp/provider/st8/St8Adapter.scala:95-104` `bonusStatus` maps any status it does not list to
  `BonusStatus.Processing` (line 104); `gp/provider/ProviderAdapter.scala:29-35` has no finished value. The read
  route (`gp/api/Endpoints.scala:127-131`) returns that word.
- The consumer side would misread it too: `rw/clients/GameProvider.scala:9-23` has no `finished`, and
  `BonusStatus.from` turns an unknown word into `Error`, which is not `playable`; `rw/steps/FreeRounds.scala:156`
  would then cancel the reward `provider_failed` during the create's poll.
- ORIGINAL: `substrate/casino-service/src/main/scala/io/eitheror/casino/St8BonusClient.scala:37`
  `isFinished = status.equalsIgnoreCase("finished")`; `:148` lists it among the quiet statuses (commit
  `b8b9491b4`, #810).

### 2. Decision

- game-provider: `BonusStatus.Finished = "finished"`; `St8Adapter.bonusStatus` gains
  `case Some("finished") => BonusStatus.Finished`. Create, read and cancel all pass through `bonusStatus`, so
  all three may answer it; no route changes.
- rewards: `BonusStatus.Finished("finished")`, `playable = true` (rounds that are spent were playable).
  `FreeRounds.pollStep` treats `Called.Done(Active | Finished)` as confirmed (record the status, phase `Live`);
  without this a create answered `processing` and then read `finished` polls to its limit and cancels the
  reward. `FreeRounds.after` already handles a playable status.

### 3. Rationale and alternatives

- One word added to an open string on the wire; the smallest thing that lets FR-007 read it.
- Alternative, a separate `finished: true` field beside `status`: rejected, the original reports it as the status
  and the feature says "answered finished".

### 4. Stored data and wire

- Wire: the `status` of `POST …/bonuses`, `GET …/bonuses/{grantId}` and `POST …/bonuses/{grantId}/cancel` gains
  the value `finished`. No new field or route.
- Stored: `ProviderStatusRecorded.status` and `FreeRoundsFlow.providerStatus`/`created` are strings; `finished`
  is a new value, old journals unaffected. The rewards view's `providerStatus` column shows it.
- Roll-out order: rewards must know `finished` no later than game-provider says it. One module version ships
  both; state it in the tasks so the two changes are not split across releases.

### 5. Tests

- `features/game-provider/free-rounds.feature`: *free rounds the game provider reports finished are read as
  finished* and the changed *…their status reported back as active, processing, finished, …*. Bound in
  `services/game-provider/src/test/scala/.../features/FreeRoundsFeatures.scala` over `St8Stub`.
- Unit, `provider/St8ProtocolSuite` (or a new `St8AdapterSuite`): `bonusStatus` of
  `{"bonus":{"instances":[{"status":"finished"}]}}` is `finished`. **Fails today** (answers `processing`).
- rewards unit, `clients/ClientsSuite`: `BonusStatus.from("finished")` is `Finished` and playable; it/
  `FreeRoundsSuite`: a create answered `processing` whose poll reads `finished` is live, not cancelled.

### 6. Amends

Spec 003 FR-025 (`spec.md:609-613`): the status list gains `finished`.
`specs/003-game-provider/contracts/routes.md:63` (and the read and cancel rows beside it);
`contracts/provider-api.md:14` (the mapping of `bonus.instances[0].status`).
Spec 011 FR-023 (`specs/011-rewards/spec.md:536`): a create or poll answered `finished` is confirmed.

### 7. Risks

None beyond the roll-out order above.

---

## FR-007: a partly played reward is finalised once the provider has reported it finished for five minutes

### 1. Verdict: REAL

- MODULES: a reward finalises only at `played >= count` (`rw/reward/Settlement.scala:87-88`) or at the `rounds-`
  timer (`rw/reward/Clocks.scala:93`, `Settlement.expire` `:91-96`). The provider is asked only while the create
  is `processing` (`rw/steps/FreeRounds.scala:146-168`), then the workflow ends in `Live` (`:143`, `:155`).
  Nothing reads `finished`. A batch the provider reports as one round counts 1 of N and holds its winnings to
  expiry (default 30 days, `Reward.activeDeadline`).
- ORIGINAL: `substrate/casino-service/src/main/scala/io/eitheror/casino/FreeSpinsProviderReconciler.scala`
  (#810). Every 2 minutes (`Config.interval`), for each grant that is `granted`, has a live provider status, and
  `1 <= spins_used < spin_count` (`isCandidate`, `:176-186`): poll `bonus/get`; first `finished` writes
  `provider_finished_at`; `finished` again after 5 minutes (`Config.grace`) writes `provider_status=finished`,
  which `tl/runtime/capabilities/finalize_free_spins_grant/handler.go:149-161` treats as due whatever the
  deadline. The finaliser then pays `accumulated` when above zero and closes the claim `CLOSED
  free_spins_finalised`, or `EXPIRED free_spins_expired_unused` when nothing accumulated (`:205-212`).

### 2. Decision

**Mechanism: one recurring ankka timer per partly played reward, named `provider-<reward>`**, on the existing
`ClockTimer`. ankka 0.18.0 has recurring timers (`TimerScheduler.createRecurringTimer`,
`modules/runtime/.../TimerRuntime.scala:168` at tag `v0.18.0`; docs `build/timers.md`, *Recurring timers*).

What the docs say that the design rests on:
- Setting a recurring timer again under the same name, handler and period "changes nothing about when it fires",
  so the clocks consumer can set it on every counted round and on every redelivery.
- A failing handler is retried for the same due time with backoff 3 s doubling to 30 s; missed due times are
  skipped, not caught up, so an outage leaves no backlog.
- "Nothing to do is success": the handler always answers `done`, including when the provider does not answer.
- Count: the docs give no limit on the number of timers. The source does: the sweeper is a cluster singleton
  polling once a second, taking at most 100 due timers a poll and waiting for the whole batch before the next
  (`TimerSweeper.scala:129`, `:170` at `v0.18.0`); the runtime's own comment sizes timers "in the hundreds of
  thousands" (`TimerRuntime.scala:20-22`). Here the count is the number of ACTIVE free-rounds rewards that are
  partly played, each due once per 2 minutes: N rewards need N/120 runs a second, so some thousands are well
  inside one batch a second. The real bound is the handler's remote call: a batch waits for its slowest
  handler, and the same sweeper wakes this service's workflow pauses (`WalletStep` back-off, the create's
  poll) and the other clocks. The ask must therefore use the service's request bound
  (`Settings.requestBound`, 2 s) and never retry inside the handler.
- A reward left partly played for its 30 days is asked 21,600 times. The original does the same.

Parts:

1. **Pure decision**, `rw/reward/Settlement.scala`: `def finished(status, tally, destination, since:
   Option[Instant], at: Instant, grace: Duration): Either[Skip, Finished]` with
   `enum Finished { First; Waiting; Due(finalisation: Finalisation) }`:
   finalised gives `AlreadyFinalised`; terminal gives `NotLive`; not partly played (`played < 1` or
   `tally.complete`) gives `NotDue`; `since` empty gives `First`; `at` before `since + grace` gives `Waiting`;
   else `Due(finalisation(tally, destination, Closed when accumulated > 0 else Expired))`, the same private
   `finalisation` the expiry uses, so status, reason and payment match the original's.
2. **Entity**, `rw/reward/Reward.scala`: a command `providerFinished(ProviderFinished(at, grace))`:
   `First` writes `ProviderStatusRecorded("finished", at)`; `Waiting` skips; `Due` writes
   `Reward.ending(s, fin, at)` (the existing `FreeRoundsFinalised` then `Closed`/`Expired`) and answers the
   payment; `AlreadyFinalised` answers `s.finalPayment`, as `finalise` does.
3. **Where "reported finished since" is stored**: on the reward. `FreeRoundsState` gains
   `providerSince: Option[Instant] = None`, set by `Reward.applied` from the `at` of every
   `ProviderStatusRecorded` (the event already carries it). `Reward.providerStatus` writes only when the word
   changes, so for `finished` it is the first sighting. No new event type.
4. **Clocks**, `rw/reward/Clocks.scala`: `Clock.Provider("provider")`; `TimerChange.Recur(clock, every)`.
   `Clocks.changes`: `RoundCounted` with `remaining > 0` gives `Recur(Provider, settings.finishedEvery)`;
   `FreeRoundsFinalised` and every ending cancel it (the existing `all`). `RewardClocks` runs `Recur` as
   `createRecurringTimer(name, every, every, ClockTimer.fire.deferred(Due(rewardId, Clock.Provider, at)))`.
   `Clocks.onDue` for `Clock.Provider`: `Fire.AskProvider` when the reward is ACTIVE free rounds, partly played
   and not finalised; else `Idle` (and the handler deletes the timer, which only a lost cancel leaves behind).
5. **Handler**, `ClockTimer.due`: on `Fire.AskProvider`, `RewardsRuntime.gameProvider(context.services)
   .status(rewardId)`; on `Called.Done(BonusStatus.Finished)` call `Reward.providerFinished` and start the
   payment it answers (`WalletSteps.current.pay`); anything else does nothing. Always `done`.
6. **Settings**, `rw/Settings.scala`: `finishedEvery = 2 minutes`, `finishedGrace = 5 minutes` (the original's;
   suites shorten them as they do `pollEvery`).

Timing: asked every 2 minutes from the first counted round; first sighting at most 2 minutes after the provider
finishes; finalised at the first ask at or after sighting + 5 minutes, so within 6 minutes of the sighting and
8 of the provider finishing. Inside SC-003's ten minutes.

Answers to the design questions:
- **The grace and spec 011 FR-024.** A round settling after finalisation is already paid on its own
  (`Settlement.round`, `:83-84`), so here the grace protects no money, unlike the original where a late round
  was lost. It still has a use: without it a round in flight splits the winnings into two payments and, to
  restricted funds, two rewards. Keep the five minutes; a round arriving inside the grace is counted normally
  and does not reset `providerSince`.
- **"Partly played" with a batch as one round**: `1 <= played < count`, as the original. A PG Soft batch counts
  1 of N on its single `round_settled`, which starts the timer. No special case.
- **Zero rounds played and the provider says finished**: the reward is not partly played, has no timer, and is
  never asked. It ends at its expiry as `EXPIRED free_spins_expired_unused`, as the original
  (`isCandidate` needs `used >= 1`). See the open decision below.
- **Partly played, nothing won, finished**: finalised `EXPIRED free_spins_expired_unused` with no wallet call,
  as the original (`handler.go:205-212`).

### 3. Rationale and alternatives

- The spec asks for the reward's own clock; the reward's clocks are already timers set by `RewardClocks` from
  events and run by `ClockTimer`. A recurring timer adds one clock and no new component.
- Alternative, a service-wide sweep (the original's): rejected by the spec (*Changes from the original*); it
  needs a view query and a singleton of our own.
- Alternative, a `watch` step looping with `thenPause` in the `FreeRounds` workflow: rejected, that workflow has
  ended by then (`Live` is `thenEnd`), it writes workflow state every 2 minutes, and its pauses are the same
  sweeper's timers anyway.
- Alternative, a single-shot timer re-armed by the handler: rejected, a handler that dies between asking and
  re-arming relies on the retry; the recurring timer cannot lose its chain.

### 4. Stored data and wire

- Stored state: `FreeRoundsState.providerSince: Option[Instant]` (new, optional, default none). Old journals:
  replay fills it from existing `ProviderStatusRecorded.at`; an old snapshot reads none, which only matters for
  `finished`, a word no old snapshot holds.
- Stored event: none new. `ProviderStatusRecorded` gains the value `finished`.
- Command: `ProviderFinished(at: Instant, grace: java.time.Duration)` with a serializer
  `reward-provider-finished` (commands are not journalled).
- Timer: `provider-<reward>`, recurring, payload the existing `Due` (`Clock`'s codec gains the wire value
  `provider`).
- Config: two settings with defaults, no environment variable needed and no module manifest value.
- Wire: none. No route, fact or field. `providerStatus` on the operator's lists may now read `finished`.

### 5. Tests

`features/rewards/free-rounds.feature`, bound in
`services/rewards/src/test/scala/.../features/FreeRoundsFeatures.scala` (the kit, `FakeGameProvider.statusFor`,
`FakeWallet`, `kit.advance`):
- *free rounds partly played that the game provider has reported finished for five minutes are paid in full and
  completed before their expiry*. **Fails today** (the reward stays ACTIVE until expiry).
- *free rounds the game provider reported finished less than five minutes ago stay live*.
- *a batch of free rounds the game provider reports as one round is paid in full once the game provider reports
  it finished* (10 rounds, one `round_settled`).

Unit, `reward/SettlementSuite`: `finished` for each branch, including zero played (`NotDue`) and played with
nothing won (`Expired`, no payment). Unit, `reward/RewardSuite`: first sighting records the status once; a second
inside the grace writes nothing; after the grace it finalises; a repeat answers the same payment.
Unit, `reward/ClocksSuite` (`Clocks.changes`/`onDue`): the timer is set by a counted round with
rounds left, cancelled by finalisation and every ending, idle on a complete or terminal reward.
Integration, `it/ClockSuite`: the provider is asked no more often than `finishedEvery` (count the fake's reads
over a window), and not at all for an unplayed reward.

### 6. Amends

Spec 011 FR-024 (`specs/011-rewards/spec.md:540-547`): a third way to finalise ("or once the provider has
reported the rounds finished for five minutes, while partly played"). FR-025 (`:549`): the `provider-` clock,
every two minutes while partly played. `specs/011-rewards/data-model.md` (`FreeRoundsState`, the timers table
near `:97`), `research.md` R10 (clocks).

### 7. Risks and open decisions

- **Open: the spec's edge case contradicts FR-007.** "The provider reports finished for a reward nothing was
  played on: it is finalised with no winnings" cannot happen when the reward is asked "only while partly
  played". Options: (a) restate the edge case as "it is not asked, and expires unused at its expiry", the
  original's behaviour; (b) also ask about unplayed rewards, which is every ACTIVE free-rounds reward every two
  minutes for up to 30 days and is new behaviour. Recommendation: (a).
- A second provider: `GameProvider.http` asks under `st8` whatever `FreeRoundsTerms.provider` says
  (`rw/clients/GameProvider.scala:52-53`). The create and cancel have the same limit today; not widened here.
- A reward in its grace still answers the launch's "oldest eligible grant" (`rw/api/FreeRoundsRoutes.scala:68-77`)
  and is attached to a new session. Harmless (the provider has no rounds left) and it is what routes a late
  credit to the reward under FR-005.

---

## FR-008: a finalised reward whose winnings payment did not start

### 1. Verdict: REAL

The hole, by reading:
1. `rw/reward/Clocks.scala:159-161`: the `rounds-` timer calls `Reward.finalise`, which persists
   `FreeRoundsFinalised` and `Closed` (`rw/reward/Reward.scala:128-136`, `ending` `:201-205`), then calls
   `WalletSteps.current.pay`.
2. If `pay` does not happen (the process dies; `WalletSteps.unwired` throws on purpose, `Clocks.scala:117-120`;
   `pay`'s `Reward.get` or the workflow start fails), ankka retries the timer (docs `build/timers.md`,
   *Delivery is at least once*).
3. The retry reaches `Clocks.onDue`, which needs `s.status == Active` for `Clock.Rounds` (`:93`): the reward is
   `CLOSED`, so `Fire.Idle`, and the timer completes. Independently `RewardClocks` deletes the timer on
   `FreeRoundsFinalised` and on `Closed` (`:72-74`), which removes a timer waiting in back-off.
4. `Reward.finalise` would re-answer the payment (`Reward.scala:133`) but nothing calls it.

Every way a finalised, unpaid reward can exist today:
- (a) Expiry path as above: **never paid**.
- (b) Round path, `rw/consumers/RoundsConsumer.scala:30`: `roundSettled` persists the finalisation, `pay` fails.
  The consumer throws, the fact is redelivered (docs `build/consumers.md`: "A handler that throws or raises does
  not advance, and the change is delivered again"), and `Reward.roundSettled` answers `AlreadyCounted` with
  `s.finalPayment` (`Reward.scala:117-119`). Repaired by redelivery; holds.
- (c) A late round's own payment, same consumer: repaired the same way (`latePaid`, `:118`).
- (d) Destination restricted funds, `rw/steps/Wiring.scala:134-138`: `pay` opens the winnings' own reward and
  then starts its step. Interrupted between the two, the own reward sits `AVAILABLE` with no step. On the round
  path redelivery repairs it; on the expiry path nothing does.
- (e) After FR-007, the provider-finished path would be a third copy of (a).
What would ever pay (a) or (d-at-expiry) today: only a redelivery of a round the reward already counted, which
does not happen on its own. Nothing reports it.

Not this defect: a payment that started and was refused (`Wiring.move`, `:52`), or one still retrying
(`WalletStep` retries without end).

ORIGINAL: commit `bd455ce3a` (#846): `finalize_free_spins_grant/handler.go:104-135` stamps `expired_at` as a
lock and a later tick resumes a grant left `expired`; the award and credit capabilities dedup by the grant id.
Same rule (recorded before paid, paid once, resumed), different path.

### 2. Decision

**A payment clock.** The durable record of "a payment is owed" is the `FreeRoundsFinalised` event; make a timer
from it that starts the payment and is retried until it has.

- `rw/reward/Clocks.scala`: `Clock.Payment("payment")`. `Clocks.changes`:
  `FreeRoundsFinalised(amount, at)` with `amount > 0` gives `Cancel(Rounds)`, `Cancel(Provider)` and
  `Set(Payment, at)` (due at once). The endings' `all` becomes every clock except `Payment`, because `Closed`
  follows `FreeRoundsFinalised` in the same write and would cancel it.
- `Clocks.onDue` for `Clock.Payment`: `s.finalPayment.fold(Fire.Idle)(Fire.Pay(_))`, whatever the status.
- `ClockTimer.due`: `Fire.Pay(p)` runs `WalletSteps.current.pay(client, rewardId, p)`. A throw fails the timer
  and ankka runs it again (3 s doubling to 30 s, without end); success removes it.
- The single claim stays `WalletStep.start` (`rw/steps/WalletStep.scala:122-128`): id `<reward>/credit`, or the
  own reward `<reward>/winnings` and its step. A second start answers the first's state and calls nothing, and
  `Reward.open` of the own reward is `same` when it exists (`Reward.scala:49-50`). So the direct calls stay
  (the expiry timer, the rounds consumer, the new finished path) as the fast path, and the payment timer is the
  repair; whichever runs second is a no-op.

Holds across a restart at any point:
- before the finalisation is persisted: the `rounds-` (or `provider-`) timer is still there and runs again;
- persisted, `RewardClocks` not yet run: the consumer is at least once from the journal, it sets `payment-`;
- `payment-` set, handler not run or failed (unwired at start-up, wallet step start failing): the timer is in
  Postgres and is retried until `pay` returns;
- own reward opened, step not started: the retry opens (no-op) and starts;
- step started: the workflow is durable and retries the wallet without end; the wallet answers the key once.
No start-up code is needed: "at start-up" is the timer's retry once `RewardsService.started` has wired.

Optional, two lines, for the spec's "or by any later round": in `RoundsConsumer`, after a `Late` answer, also
start `answer.state.finalPayment`. Not needed for correctness once the clock exists; recommend leaving it out and
restating FR-008 (below).

### 3. Rationale and alternatives

- Alternative, let a due `rounds-` timer on a finalised reward re-answer the payment (the drift's first
  suggestion): rejected, `RewardClocks` deletes that timer on the very events that create the debt, so it also
  needs the cancel rules bent by close reason; a clock of its own is cleaner and covers every path.
- Alternative, start the payment from the `RewardClocks` consumer directly: rejected, a failing consumer blocks
  every reward's clock events behind it while the wiring is absent; a timer fails alone.
- Alternative, record `PaymentStarted` on the reward and sweep at start-up: rejected, a new event, a view and a
  sweep for what the keyed start already decides.

### 4. Stored data and wire

- Timer: `payment-<reward>`, single, payload the existing `Due`; `Clock`'s codec gains the wire value `payment`.
- Stored events and state: none new. Fact, route, field, config: none.
- A rebuild or redelivery of `RewardClocks` re-sets `payment-` for rewards finalised long ago; each fires once,
  finds its step started and does nothing (a `Reward.get` and a workflow `start` each).

### 5. Tests

`features/rewards/free-rounds.feature`, bound in `features/FreeRoundsFeatures.scala`:
- *free rounds completed at their expiry whose payment did not start are paid once when their clock next runs*:
  set `WalletSteps.current` to one that throws, let `rounds-` fire (the reward closes), install the wiring
  again, await one credit at `FakeWallet`. **Fails today** (never paid).
- *free rounds already paid are paid nothing more when their clock runs again*: set `payment-<reward>` due again
  through the kit's timers; the fake wallet's calls are unchanged.

Integration, `it/SettlementItSuite` (the suite the drift names): the same interruption for destination
restricted funds, stopped between the own reward's open and its step's start (the own reward is opened by hand,
then the payment clock runs): awarded once under `<reward>/winnings`. And the FR-007 path with the wiring absent
at the moment of finalisation. Unit, `reward/ClocksSuite`: `FreeRoundsFinalised` with an amount sets `payment-` and the
`Closed` after it does not cancel it; with amount zero nothing is set; `onDue(Payment)` is idle without a final
payment.

### 6. Amends

Spec 011 FR-024 (`spec.md:540-548`) and SC-003 (`:629-630`): "the payment is started by the reward's `payment`
clock from the finalisation's record, and by whoever finalised it; either is the one start". FR-025 / research
R10 and `data-model.md`'s timers: the `payment-` clock, not cancelled by an ending.

### 7. Risks and open decisions

- **Open: FR-008's wording** "by the reward's clock, at start-up, or by any later round". The design satisfies
  it with the clock alone (which is what runs at start-up). Options: (a) restate as "by the reward's clock,
  which runs again after a restart"; (b) add the late-round start too. Recommendation: (a).
- Rewards already finalised and unpaid before this ships are not found by it (their event is behind the
  consumer's progress). No brand runs on these modules with real money yet, so none exist; the migration (spec
  019) opens rewards afresh. Say so in `research.md`.

---

## FR-009: the simulator can play what FR-005 to FR-007 need

### 1. Verdict: REAL for the stand-in's drift; two of the four shapes are not in the original at all

- MODULES `services/game-provider-simulator/src/main/scala/io/eitheror/casino/simulator/st8/Instructions.scala:85-110`
  (`/test/free-spin`): the win is sent with `provider_kind` `credit` (`:96`), no trailing credit, and the answer
  has no `trailingCredit`. `provider-core/src/main/scala/io/eitheror/casino/provider/st8/BonusBook.scala:58`
  marks a spent instance `used`. `simulator/st8/OperatorApi.scala:73-76` `envelope` emits `remaining` on each
  instance.
- ORIGINAL `tests/fake-st8/main.go` at `origin/main`: the win is `free_credit` (`:449`); a winning free round
  ends with a trailing `free_credit` 0.00, on by default and switchable by `trailingZeroCredit`
  (`:372-373`, `:459-466`, `wantTrailingZeroCredit` `:1018-1027`), commit `de67efe22` (#776); the answer carries
  `trailingCredit` (`:476`); a spent instance is `finished` (`:413`) and `bonus/get`, create and cancel
  instances are `{player, status}` with no `remaining` (`bonusInstancesJSON` `:155-168`), commit `b8b9491b4`.
  `/test/win` takes an opt-in `trailingZeroCredit` (`:961-964`, `:1004`).
- **Not in the original**: a batch played as one round, and a win with no debit. `fake-st8` has neither (no hit
  for either in `main.go`); the original proves them with unit specs (`St8FreeSpinsRoundCreditSpec`,
  `FreeSpinsProviderReconcilerSpec`). They are new instructions and spec 020 must name them under *Changes from
  the original*.

### 2. Decision

Simulator and `provider-core`:
- `Instructions` `/test/free-spin`: the credit's kind is `free_credit`; body gains the optional booleans
  `trailingZeroCredit` (default true), `batch` and `noDebit` (both default false; `Http.read` takes `booleans`).
  After a non-zero win with trailing on, a third call: `credit`, 0.00, `free_credit`, a new transaction id, the
  same round. The answer gains `trailingCredit` (the brand's answer, or null), keys sorted as now
  (`credit, debit, remaining, roundId, trailingCredit`); a failed trailing send is
  `502 adapter trailing free_credit error: …`.
  - `batch: true`: one round for the whole instance. `BonusBook.Spend` gains `all: Boolean = false`; with it the
    instance goes to 0 and `finished`. Sends free debit, free credit of `winAmount`, trailing zero.
  - `noDebit: true`: spends one round and sends the `free_credit` alone on a new round (no `free_debit`, no
    trailing credit); the answer's `debit` is null.
- `BonusBook.spend`: `finished` at zero, not `used` (and the `Instance` doc).
- `OperatorApi.envelope`: instances are `{player, status}`. `GET /test/bonus/{id}` keeps `remaining` (the
  original's test hook does).
- `provider-core` test fixture `TestGame.spendFreeRound` (`:116`): `finished`, to stay "as `BonusBook.spend`".
- `/test/win`'s opt-in trailing zero: carry it too (ten lines, the original has it, and it is how the #674
  regression is exercised on a paid round). Not required by FR-009; drop it if the build wants the minimum.

The house provider (`services/provider/`, shared `games` project): **no code change.** It does not use
`BonusBook`; it relays the owning game's instances and status word
(`services/provider/.../edge/operator/OperatorApi.scala:124-141`), and its games send a round per free entry,
so their rewards complete by count. Its envelope still carries `remaining`, which real ST8 does not; game-provider
ignores the field. Recommend one sentence in spec 026's `contracts/game-contract.md` (`:42-44`) that a spent
instance's status is `finished`, so a house game is read like ST8; no build work.

### 3. Rationale and alternatives

- Optional fields on the existing instruction keep the original's tests driving the simulator unchanged (spec
  020 FR-014): the stand-in ignores unknown fields, and so do the old bodies here.
- Alternative, new routes (`/test/free-spin-batch`, `/test/free-credit`): rejected, three routes to do one
  thing with two switches, and ankka's "no two endpoints share a prefix" rule makes more routes dearer.

### 4. Stored data and wire

- Simulator wire: `/test/free-spin` request and answer as above; operator API instances lose `remaining`;
  instance status `finished`. `BonusBook.Spend` (a command) gains a defaulted field. The book's stored state
  keeps its shape; `used` remains readable in old local state and is simply never written again. The `tools`
  project holds no brand data.
- **Recording**: `tests/port/simulator/OperatorApi_BonusLifecycle.json` records `remaining` on every instance
  (taken at the original's `21da61f0`), and `OperatorApiParitySuite` replays it, so it fails once `envelope`
  changes. It must be retaken in this build. That is not "recording the original": `fake-st8` is one Go
  program run on its own (`tests/port/simulator/README.md`), driven by `tests/original/record_operator_api.py`.
  The other three recordings are unaffected.

### 5. Tests

`features/simulator/catalogue-and-free-rounds.feature`, bound in
`services/game-provider-simulator/src/test/scala/.../steps/CatalogueFeatures.scala`:
- changed *a free round spent … sends a free debit of zero, a free credit of the win and a trailing free credit
  of zero, and decrements the instance* (marked `finished` at zero). **Fails today** (kind `credit`, two calls,
  `used`).
- added *a batch of free rounds spent as one round sends one round for the whole instance and marks it finished*.
- added *a free round's win sent with no debit sends a credit alone on a new round*.

Unit: `core/EntitySuite` (`:88` asserts `used` today; becomes `finished`, plus `Spend(all = true)`);
`st8/WireSuite` for the envelope without `remaining` and the answer with `trailingCredit`;
`port/OperatorApiParitySuite` over the retaken recording.
SC-003's end-to-end run (simulator, game-provider, rewards, wallet together) belongs to the kind suites in CI,
not to a service's own kit; name it in the quickstart rather than as a task of this service.

### 6. Amends

Spec 020 FR-013 (`specs/020-game-provider-simulator/spec.md:291-292`): a free round is a `free_debit` of 0.00,
a `free_credit` of the win and, after a win, a trailing `free_credit` of 0.00. FR-007 (`:266-269`): instances
carry player and status; a spent instance is `finished`. FR-014 (`:293-295`): the free-spin instruction's three
optional fields. *Changes from the original*: the batch and no-debit shapes. `contracts/st8-wire.md:51`, `:88-89`,
`:117`.

### 7. Risks and open decisions

- **Open: the recording.** Options: (a) retake `OperatorApi_BonusLifecycle.json` from `fake-st8` at
  `origin/main` in this build (needs Go and the original's `tests/fake-st8` source; extract it with
  `git archive` so the original's checkout is not touched); (b) edit the recording by hand to the new shape with
  a note in its README, and retake later. Recommendation: (a); the spec's "retaking is a follow-up" was written
  for FR-001 to FR-003, which need the whole original.
- **Open: the two new shapes are assumptions about ST8.** A batch is modelled as free debit, free credit of the
  total, trailing zero on one round; a no-debit win as a lone `free_credit`. The original records only that PG
  Soft "reports a whole batch as one round" and that a non-zero credit arrived with no debit. If Trevor has the
  production callbacks for either (the #697 and #810 incidents), the scripts should match them.
  Recommendation: build as described, and say in spec 020 that the shapes are inferred.

---

## FR-010: the kind of game sent with a bet

### 1. Verdict: REAL

- MODULES: `gp/api/Launch.scala:82` puts the catalogue's category on the ticket, and the catalogue's category is
  ST8's text (`gp/provider/st8/St8Adapter.scala:116`). `Callbacks.debit` passes `t.gameCategory` (`:222`),
  `gp/clients/WalletClient.scala:78-79` sends it as both `gameType` and `category`, and the wallet looks the
  rate up by `gameType` (`services/wallet/.../api/ServiceEndpoint.scala:85`,
  `config/BrandConfigEntity.scala:28-29`: no key, so `BrandConfig.DefaultRate`, 100). The backoffice sets rates
  under `slots, table, live_dealer, poker, bingo, sports`
  (`services/backoffice/src/web/areas/configuration/brand.tsx:227`). "Video Slots" matches none, so every bet
  counts in full whatever the brand set.
- ORIGINAL: commit `c7424a6dd` (#777). `St8TokenStore.gameContributionCategory` (`:386-400`) maps the catalogue's
  category through `GameContributionCategory.normalise` and stamps it on the wallet token at launch (two call
  sites in `St8Routes.scala`); empty when the game is unknown, unmapped or the read fails. The wallet uses the
  bet's `gameType` both for the brand's rate and as the funding handler's `game_category`
  (`substrate/wallet-service/.../WalletRoutes.scala:1481-1483`, `:1498`), so in the original a record's
  `category:` override and scope keys are in the same six words (`placebet_test.go:603` uses `category:table`).

The original's table, in full (`substrate/casino-st8-adapter/src/main/scala/io/eitheror/casino/st8/GameContributionCategory.scala`;
matched on the category trimmed and lower-cased):

| ST8 category | kind |
|---|---|
| Video Slots | `slots` |
| Table Games | `table` |
| Blackjack | `table` |
| Roulette | `table` |
| Baccarat | `table` |
| Dragon Tiger | `table` |
| Craps | `table` |
| Top Card | `table` |
| Live Dealer | `live_dealer` |
| Live Blackjack | `live_dealer` |
| Live Baccarat | `live_dealer` |
| Live Roulette | `live_dealer` |
| Live Poker | `live_dealer` |
| Live Sic Bo | `live_dealer` |
| Live Dragon Tiger | `live_dealer` |
| Live Lottery | `live_dealer` |
| Live Lobby | `live_dealer` |
| Game Show | `live_dealer` |
| Money Wheel | `live_dealer` |
| Poker | `poker` |
| Virtual Sports | `sports` |
| Casual Games | none (counts in full) |
| Crash Games | none |
| Scratch Card | none |
| Lottery | none |
| Fishing Games | none |
| Lobby | none |

27 categories (production catalogue, 2026-11-04): 21 map to five kinds, 6 are left out on purpose. Anything
else, or a blank, maps to none. **No category maps to `bingo`**: the key exists on the brand's rates (the
original's `BonusConfig` and its `BrandConfigPage`, and so the backoffice here) and nothing ST8 lists reaches it.

### 2. Decision

- New `gp/catalogue/ContributionKind.scala`: the table above and `def of(category: String): Option[String]`,
  with the six kinds as constants (`bingo` named, mapped by nothing).
- `gp/api/Launch.scala:82`: the ticket's `gameCategory` becomes
  `game.flatMap(_.fields).flatMap(f => ContributionKind.of(f.category))`. Line 97 (the game session opened at
  `players`) keeps the catalogue's own category: it is for display and reporting, as is the round's `gameType`
  (`Openings.catalogued`).
- Nothing else. `WalletClient` goes on sending the ticket's value as `gameType` and `category`, which now
  matches the original on both (the bet's `category` is the kind, so a reward's `category:table` rule works as
  it does there). The wallet and the backoffice do not change.
- An existing open game session keeps the ticket it has (the raw category), so its bets go on counting in full
  until the session ends: generous, never blocking, and the same as today. No brand takes real money on these
  modules yet, so nothing is back-filled.
- The house provider's games (spec 026) register a free-text category (`features/games/contract.feature:11`
  registers "pools"). Under the table it maps to none and counts in full. No change to `services/provider/`.

### 3. Rationale and alternatives

- At launch, on the ticket, as the original: one lookup per session, none on the money path.
- Alternative, map at each bet in `Callbacks`: fixes sessions already open, but `of` would then have to accept
  its own output (a ticket issued after the change holds `slots`, which the table does not list), and no session
  that matters exists.
- Alternative, map in the wallet: rejected, the wallet does not know providers' categories and spec 002 keys the
  rate by game type.
- Alternative, `of` also accepts the six kinds as themselves (so a house game registered as `bingo` or the
  simulator's `slots` and `table` count at the brand's rate): see the open decision.

### 4. Stored data and wire

- Stored: `TicketState.gameCategory` and `BetJob.gameCategory` keep their type; the value written from now on is
  a kind or none. Old tickets read as before.
- Wire: the wallet's bet body is unchanged in shape; `gameType` and `category` carry a kind or `""`.
  No fact changes (`round_settled.game_type` is the round's own, from the catalogue).
- Config, manifest: none. No recordings to retake (the wallet has none; game-provider's recordings do not
  record the wallet call).

### 5. Tests

`features/game-provider/rounds.feature`, bound in `features/RoundFeatures.scala`:
- *a bet is sent to the wallet with the kind of game the brand sets a contribution rate for*: a catalogue game
  under "Video Slots", launched, debited; `FakeWallet`'s bet has `gameType` `slots`. **Fails today** (it has
  "Video Slots").
- *a bet on a game whose category maps to no kind is sent with no kind and counts in full* ("Crash Games":
  `gameType` empty). The "counts in full" step is the wallet's rule; bind it here as the empty kind and prove
  the rate in the wallet's own suite (an existing case of `switchesFor("")`, or one added to the brand
  configuration suite, `config/BrandConfigSuite`).
- *every category the game provider lists maps to one kind a brand sets a contribution rate for, or to none*:
  over the 27 above.

Unit: `catalogue/ContributionKindSuite`, the original's `GameContributionCategorySpec` carried over (each row,
case and surrounding spaces, blank, unknown). `tickets`/`features/LaunchFeatures`: the issued ticket holds the
kind. SC-005's "wagering moves by the rate" across services is the wallet's existing rate tests plus this; the
cross-service run is a kind suite.

### 6. Amends

Spec 003 FR-008 (`spec.md:494-499`): the ticket carries the kind of game the catalogue's category maps to.
FR-012 (`:524-526`): "with the game, the kind of game and the provider". `data-model.md:17` (`gameCategory`).
`contracts/neighbours.md:25` (what `gameType` and `category` hold), `contracts/callbacks.md:87`.

### 7. Risks and open decisions

- **Open: first-party and simulated games.** With the original's table alone, a house game and every game of
  the simulator's catalogue (`services/game-provider-simulator/src/main/resources/games.json`: `slots`, `table`)
  count in full, since those words are not ST8 categories. Options: (a) the table as it stands (the spec's
  assumption); a house game that should count at a rate registers an ST8 category name; (b) `of` also accepts a
  kind as itself, new behaviour to name under *Changes from the original*, which also gives `bingo` a way in.
  Recommendation: (a) for this spec; (b) belongs with spec 026 if eitheror's own games are to carry rates.
- The spec's assumption reads "27 of ST8's, to five kinds"; precisely it is 21 to five kinds and 6 to none.
- ST8 adding a category is counted in full until the table gains it. The original accepts that.

---

## Files the build is expected to touch

**game-provider** (`services/game-provider/`)
- `src/main/scala/.../api/callbacks/Callbacks.scala` (FR-005)
- `src/main/scala/.../rounds/Settlement.scala`, `rounds/MoneyMoves.scala` (FR-005)
- `src/main/scala/.../provider/ProviderAdapter.scala`, `provider/st8/St8Adapter.scala` (FR-006)
- `src/main/scala/.../catalogue/ContributionKind.scala` (new), `api/Launch.scala` (FR-010)
- `src/test/scala/.../rounds/SettlementSuite.scala`, `rounds/RoundSuite.scala`,
  `features/RoundFeatures.scala`, `features/FreeRoundsFeatures.scala`, `features/LaunchFeatures.scala`,
  `provider/St8ProtocolSuite.scala`, `catalogue/ContributionKindSuite.scala` (new), `it/St8Stub.scala`,
  `it/FakeWallet.scala` (if it does not yet expose the bet's `gameType`)
- `README.md` if it lists the statuses

**rewards** (`services/rewards/`)
- `src/main/scala/.../clients/GameProvider.scala`, `steps/FreeRounds.scala` (FR-006)
- `src/main/scala/.../reward/Settlement.scala`, `reward/Reward.scala`, `reward/Model.scala`,
  `reward/Clocks.scala`, `Settings.scala` (FR-007, FR-008)
- `src/test/scala/.../reward/SettlementSuite.scala`, `reward/RewardSuite.scala`, `reward/ClocksSuite.scala`,
  `features/FreeRoundsFeatures.scala`, `it/ClockSuite.scala`, `it/SettlementItSuite.scala`,
  `it/FreeRoundsSuite.scala`, `it/FakeGameProvider.scala`, `clients/ClientsSuite.scala`

**game-provider-simulator** (`services/game-provider-simulator/`)
- `src/main/scala/.../st8/Instructions.scala`, `st8/OperatorApi.scala` (FR-009)
- `src/test/scala/.../steps/CatalogueFeatures.scala`, `core/EntitySuite.scala`, `st8/WireSuite.scala`,
  `port/OperatorApiParitySuite.scala` (only if the replay names fields)

**provider-core** (`provider-core/`)
- `src/main/scala/.../st8/BonusBook.scala` (FR-009)
- `src/test/scala/.../TestGame.scala`

**wallet** (`services/wallet/`)
- a test only, if no existing case shows an empty game type counting in full (FR-010)

**recordings**
- `tests/port/simulator/OperatorApi_BonusLifecycle.json`, `tests/port/simulator/README.md` (FR-009)

**specs and features**
- `specs/003-game-provider/spec.md`, `data-model.md`, `contracts/routes.md`, `contracts/provider-api.md`,
  `contracts/callbacks.md`, `contracts/neighbours.md`
- `specs/011-rewards/spec.md`, `data-model.md`, `research.md`
- `specs/020-game-provider-simulator/spec.md`, `contracts/st8-wire.md`
- `specs/026-games-provider/contracts/game-contract.md` (one sentence, optional)
- `specs/034-drift-corrections/spec.md` (the restated edge case and FR-008 wording, if Trevor agrees),
  `research.md`
- `features/` are already written on this branch; no further change expected

**Not touched**: `services/provider/`, `services/backoffice/`, `contract/`, module manifests, brand values.

# wallet-games: drift since 21da61f0 (2026-10-09)

ORIGINAL paths are at `origin/main`. MODULES paths are under `~/Documents/projects/eitheror/ankka-modules`.
The wallet has no recordings (`tests/port/wallet` does not exist); its arbiter is the handler fixtures
converted from `starter-packs/wallet/handlers/*.test.tl`, last converted 2026-10-28 (spec 025 R6). Three
of the PORT items below are already listed in `specs/002-wallet/spec.md` "Notes for a later amendment"
and their fixture cases are ignored in `services/wallet/src/test/scala/.../entity/fixtures/*FixturesSuites.scala`
under `FixtureRunner.Since002`.

## PORT

### 1. Bonus cap drawn at payout, not at request (#684 6e88ed8d4; original spec 251) — L
- ORIGINAL: `starter-packs/wallet/handlers-go/internal/funding/complete.go`, `withdraw.go`, `close.go`,
  `placebet.go`; guests `create-`, `cancel-`, `reject-`, `fail-`, `complete-`, `reverse-withdrawal-request`;
  `specs/251-bonus-cap-lifecycle/`. The request records a cap plan (`cap_draws`, `requested_amount`,
  `voided_amount`) and leaves the cap record untouched; completion applies the draws and voids;
  cancel, reject and fail return the full requested amount; reverse returns `applied_cap_draws` to caps
  still open; a pending-cap record closes when real balance settles at zero (bet, admin debit, clawback).
- MODULES: `services/wallet/.../funding/Resolver.scala` `withdraw` (lines 510-590) draws the caps,
  closes them and voids at the hold; `WalletEntity.hold/release/confirm/reverse` (533-625): `confirm`
  moves nothing, `release` credits `request.amount`. So two cancelled withdrawals still burn deposit
  headroom, the defect 251 fixed. Fixtures ignored: `Since002.WithdrawalPlans`, `Since002.CapCloseAtZero`.
- Amends: spec 002 (FR-023 hold, release, confirm, reverse), spec 025 (the hold's three debits and
  their parts move to confirm), spec 007 payouts (what a release returns; `voidedAmount` on the request).
- Recordings: none for the wallet; reconvert the withdrawal fixtures. `payouts` recordings that show
  `voidedAmount`/`paidAmount` at request time would change and need retaking.
- Depends on: payouts (the request's lifecycle calls). Open question already in spec 002: whether
  the original's reverse credits the whole hold or the paid amount.

### 2. Only the primary bonus is spendable (#698 a1c67e80d; original spec 254) and the primary handover (#812 00b12ae62 wallet part; spec 257 FR-019) — M (+S)
- ORIGINAL: `handlers-go/internal/funding/placebet.go`, `creditwin.go`, `rules.go`, `helpers.go`,
  `projection.go`, `forfeit-bonus/main.go`; `substrate/wallet-service/.../WalletRoutes.scala`,
  `RestrictedBalanceBackfill.scala`; `specs/254-*`. Only the first ACTIVE record funds a stake, binds
  max stake and is the reported restricted balance; a second grant is queued; a zero win on an emptied
  primary forfeits it and the queued record becomes primary; a forfeit records the forfeited record's
  own balance. #812 adds `PrimaryHandover.scala`: when the primary leaves ACTIVE and another is queued,
  the wallet route reports old and new primary so the queued grant is resumed.
- MODULES: `Resolver.fundableRecords` (line 23) is every ACTIVE record with a balance and `placeBet`
  draws across them; `WalletState.restrictedBalance` sums every open record. `switchPrimary` exists
  (spec 002 FR-019) but nothing queues. Fixtures ignored: `Since002.TwoRecords` (13 cases across
  place-bet, credit-win, rollback-bet, award-bonus, close-pending-cap, deposit, game-provider-credit).
- Amends: spec 002 (FR-005, FR-009, FR-021, FR-028), and spec 011 for what a queued grant shows.
- Recordings: none for the wallet; `rewards` recordings that show a second bonus's balance summed
  into `bonusBalance` would change.
- Depends on: rewards (paused/resumed grants, the 257 ladder), player SDK balance display.

### 3. Deposit turnover as a ledger per deposit record (#643 6d65c36b3; ClickUp 869ev4rgz) — M
- ORIGINAL: `handlers-go/internal/funding/depositrecord.go`, `internal/apply/records.go`,
  `handlers/deposit.tl`, `substrate/wallet-service/.../DepositTurnoverStamp.scala`,
  `substrate/casino-service/.../DepositTurnoverView.scala`. Each deposit is a record PENDING → CLEARED
  → CLOSED, wagering clears the oldest first, a record closes when deposit-origin cash is gone and no
  round is open, a rollback restores exactly and may reopen a CLEARED record.
- MODULES: one `depositTurnoverPending` amount on `WalletState`, reduced by a stake's deposit part
  (`WalletEntity.placeBet` ~284) and closed whole by `closesTurnover` (spec 025 FR-003b). The
  `recentDeposits` statuses are set together, not per record. Fixture ignored: `Since002.TurnoverLedger`.
  Spec 025 Assumptions names this as a later amendment.
- Amends: spec 002 (FR-022 turnover model, FR-029 reads). Backoffice (spec 030) would show the
  per-deposit lifecycle; `services/backoffice/src/web/areas/players/wallets.tsx` is the place.
- Recordings: none for the wallet. Depends on: payouts' turnover gate reads the pending amount.

### 4. A credit-only free-spin win goes to the grant, not real balance (#697 9f6c90ed6, adapter part) — S
- ORIGINAL: `substrate/casino-st8-adapter/.../St8Routes.scala` credit branch ("Credit-only free-spin
  round"): a non-zero credit with no debit indexed for its round, in a session whose token carries a
  free-spins grant, tags the round with the grant and never calls the wallet.
- MODULES: `rounds/MoneyMoves.credit` asks `Settlement.credit(openBets, …, state.freeRoundsGrant.isDefined)`;
  the round is tagged only by a zero or free debit (`MoneyMoves.debit`), and `Callbacks.credit` passes
  no grant in the job. A credit with no debit therefore becomes `WalletCall.ProviderCredit`: real money.
- Amends: spec 003 (FR-013, FR-014). Recordings: `TestScenarioFreeSpinsPlay_*` would gain a case; the
  existing ones are unaffected. Depends on: nothing (rewards already counts a tagged round).

### 5. The contribution category on the ticket is a rate key (#777 c7424a6dd) — S
- ORIGINAL: `substrate/casino-st8-adapter/.../GameContributionCategory.scala` maps ST8's 27 catalogue
  categories to `slots`, `table`, `live_dealer`, `poker`, `sports`; unlisted ones count at 100%.
- MODULES: `api/Launch.scala:82` stamps the catalogue's raw category (ST8's text, `St8Adapter.scala:116`)
  on the ticket; `WalletClient` sends it as `gameType`; the wallet looks it up in
  `contributionRateByGameType` (`BrandConfigEntity.switchesFor`), which the backoffice keys by
  `slots, table, live_dealer, poker, bingo, sports` (`services/backoffice/src/web/areas/configuration/brand.tsx:227`).
  "Video Slots" matches no key, so every bet counts at 100%: the observable defect #777 fixed.
- Amends: spec 003 (FR-008 ticket, FR-012 bet). No wire shape changes; no recordings to retake.

### 6. A game is hidden until its release date (#672 a56d78629) — S
- ORIGINAL: `substrate/casino-service/.../GameRoutes.scala` (`GameItem.isReleasedBy`, beside the
  deprecation gate), `St8GameSeeder.scala`.
- MODULES: `catalogue/CatalogueReads.browse` filters on `deprecationDate` only; `releaseDate` is stored
  and served, and the comment at `api/Endpoints.scala:172` leaves the gate to the sibling caller.
- Amends: spec 003 (FR-023 catalogue). Recordings: the catalogue recordings hold only if no recorded
  game has a future release date. Player site "new games" row (spec 027) reads the same route.

### 7. `finished` free rounds are reported (#810 b8b9491b4, provider part) — S
- ORIGINAL: `substrate/casino-service/.../St8BonusClient.scala` (`isFinished`),
  `FreeSpinsProviderReconciler.scala` (polls `bonus/get` for partly played grants, marks
  `provider_status=finished` after a 5-minute grace; the finaliser treats that as due).
- MODULES: `provider/st8/St8Adapter.bonusStatus` maps any status it does not list, `finished`
  included, to `processing`; `BonusStatus` has no finished value.
- Amends: spec 003 (FR-025), then spec 011 for the reconciler. Depends on: rewards. Note for rewards:
  `Reward.roundSettled` counts a round once by id, and PG Soft sends a whole batch as one round.

### 8. Simulator follows fake-st8's free-round protocol (#776 de67efe22, #810 fake-st8 part) — S
- ORIGINAL: `tests/fake-st8/main.go`: a free round's win is `free_credit`, a winning free round ends
  with a trailing `free_credit` 0.00 (`trailingZeroCredit`, default on; opt-in for `/test/win`);
  `bonus/get` instances carry `{player, status}` only and a spent instance is `finished`, not `used`.
- MODULES: `services/game-provider-simulator/.../st8/Instructions.scala:85-110` sends `credit` and no
  trailing zero; `OperatorApi.envelope` still emits `remaining` and `used`.
- Amends: spec 020 (FR-007, FR-013, FR-014). Recordings to retake: `tests/port/simulator/OperatorApi_BonusLifecycle.json`
  and the free-spin instruction recordings.

## UI

- #763 28455497f, #764 faa6a4239 (S): the game named on bet, win, rollback and loss activity rows and in
  both activity CSV exports. Counterpart: `services/backoffice/src/web/areas/players/wallets.tsx`
  (rows link to the round, no game name; the wallet's `TransactionRow` has `roundKey` only) and
  `rounds.tsx` (names the game). No activity CSV export exists in the backoffice.
- #679 d5f6e07fe (S): free spins read as free spins with stake and win. Backoffice counterparts already
  read them (`players/rounds.tsx:157`, `players/rewards.tsx:82-92`). Player history in the SDK is wallet
  transactions, which a free round never reaches.
- UI halves of PORT items: #643 backoffice turnover lifecycle; #698 player header shows the primary's
  balance; #691 player detail shows the pools.

## Notable PRESENT

- #691 (253) pools: `funding/Pools.scala`; `wire/Wire.scala:107-110,175-177` (spec 025).
- #683 (250) real stake and win on the round: `rounds/RoundModel.scala` `realStakeAndWin`; `facts/RoundFacts.scala` `realStakeCents`.
- #674 running win total: `rounds/Round.scala` fold `CreditRecorded` (`win = r.win + tx.amount`); `rewards/.../Reward.roundSettled` counts once per round id.
- #710 loss forfeits the grant: `Resolver.settleLoss` (387-412); `publish/Facts.scala:99-102`.
- #769 whole multiplier applied at deposit: `wire/Wire.scala:74`; `WalletEntity.deposit` (254-255).
- #789 blank payment reference refused: `api/ServiceEndpoint.scala` deposits route, `contract/.../money/Key.scala:20-22`. Code is `MISSING_KEY`, not `PAYMENT_REF_REQUIRED`.
- #770 `maxStake: Option[Long]`: `wire/Wire.scala:54`.
- #800 pending turnover accumulates: `WalletEntity.scala:50`.
- #798 terminal snapshot: `payouts/.../request/Model.scala` `TerminalRef`; `queue/WithdrawalQueue.scala:48`.
- #682 lifecycle detail: `payouts/.../api/OperatorEndpoint.scala` `detail` (`balancesAtRequest`, `transitions`), `history`. `balance_after_return` is not kept.
- #788 lobby and deposit URLs: `api/callbacks/Callbacks.scala` `check`; `config/ProviderConfiguration.scala:35`.
- #854 own wallet only: `api/AudienceEndpoints.scala:325-340`.

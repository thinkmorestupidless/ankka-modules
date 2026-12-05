# payouts-rg: drift since the pins

Pins: payouts `e7d8f2de` (2026-10-30); responsible gambling `a78decf1` (2026-10-26, ported from code,
never recorded). ORIGINAL read at `origin/main` (`3eac7e33a`, 2026-12-04). ORIGINAL paths below are
under `substrate/casino-service/src/main/scala/io/eitheror/casino/` unless given in full; MODULES
paths under `services/payouts/src/main/scala/io/eitheror/casino/payouts/` unless given in full.

26 commits classified (3 of them before the pin, reported because asked): 5 PORT, 7 PRESENT (2 of
them pre-pin), 9 NA, 5 UI (1 pre-pin), 0 UNSURE.

## PORT

### 1. Per-coin withdrawal minimums: `a8b87010e` (#855, 2026-11-26). Size M.

**ORIGINAL.** No spec number (ClickUp 1amh1wahg27).
- `BrandConfigRoutes.scala`: `withdrawal-config` GET and PUT carry `withdrawalMinimums`, a map of
  coin to a decimal of EUR. Keys are upper-cased and must match `^[A-Z0-9]{2,10}$`; a value is a
  non-negative number or `null` (`null` and 0 clear it). An invalid body saves nothing and answers
  400 `invalid_withdrawal_minimums` with `details`. Absent means no change.
- `SubstrateTwinClient.scala`: stored as `withdrawal_min_<coin>_minor_units` on the SubBrand twin.
- `WithdrawalLimitChecker.scala`: the minimum is checked first, before the weekly and monthly
  limits, only when the request names a `cryptoCurrency`, only for EUR wallets, failing open.
- `WithdrawalRoutes.scala`: refusal 422 `WITHDRAWAL_BELOW_MINIMUM` with `scheme`, `minimumAmount`
  (major units) and `currency`.
- `WithdrawalTerminalRoutes.scala`: the terminal listing gains `withdrawalMinimums` and
  `withdrawalMinimumsCurrency` when any is set.
- UI: backoffice `BrandConfigPage.tsx` (a per-coin table in Withdrawal Controls, coins from the
  Cozeni and Morphosis catalogue); player `WithdrawalPage.tsx` and `lib/withdrawalMinimum.ts` (the
  currency label beside the amount, the minimum shown before submit, the refusal rendered).

**MODULES.** Nothing. Read `limits/Limits.scala`, `limits/Model.scala`, `limits/WithdrawalLimits.scala`
(weekly and monthly pairs only), `request/Gates.scala`, `request/Refusals.scala` (no below-minimum
refusal), `api/ConfigEndpoint.scala` (`{limits: {<currency>: {weekly, monthly}}}` only),
`api/Accounts.scala` `terminals` (no minimums in the listing). `grep` for `minimum` and
`BELOW_MINIMUM` over `services/payouts`, `specs/007-payouts`, `features/payouts`: no hit.
`services/backoffice/src/web/areas/configuration/brand.tsx` is the config screen that would carry it.

**Amends** spec 007 (FR-005a/b, the config routes, the terminal listing, R4's order of gates); spec
030 for the backoffice config screen; spec 027 when a withdrawal screen exists. MODULES limits are per
currency in minor units and fail closed (spec 007's declared divergence), so the port should key a
minimum by currency and coin rather than copy "EUR only, fail open".

**Recordings.** New wire shapes: a new refusal, a new field on two reads and on the config write.
New recordings must be taken at a later pin (below-minimum refused; at the minimum accepted; the
listing with minimums; the config round trip; invalid key). Existing recordings are unaffected (no
minimum configured means the old behaviour).

**Depends on** backoffice (config screen); psp-gateway's terminal `coins` already reach payouts.

### 2. Password confirmation and `bank_account_added` on saving a destination: `0c138cddf` (#799, 2026-11-06). Size M.

**ORIGINAL.** Spec 261 (`specs/261-bank-account-added/spec.md`). `PayoutDestinationRoutes.scala`:
- `POST .../payout-destinations` requires `currentPassword`: missing is 400
  `"currentPassword is required"`; the IBAN's shape is checked next (422 `INVALID_IBAN`); then the
  password is verified by a direct login to the brand's realm: wrong is 400 `INVALID_PASSWORD`, the
  realm failing is 503 `SERVICE_UNAVAILABLE`; only then the profile and name checks.
- On success it dispatches CRM event `bank_account_added` with `account_name` (the holder's full
  name) and `masked_iban` (first four, `...`, last four) (`CrmService.scala`,
  `CustomerIOConfigRoutes.scala` seed), and writes an account event `bank_account_added` so the
  backoffice activity log shows it (`PlayerProfileRoutes.scala` maps it to "Bank account added").
- UI in `3d4a99af3` (#806): the form's password field and messages.

**MODULES.** `api/Accounts.scala` `save` reads `firstName, lastName, iban, label, setAsDefault` and
calls `PlayerPayouts.saveDestination` (`player/PlayerPayouts.scala`): no password, no realm call.
`facts/Facts.scala:122-131` publishes a `platform.audit` record `payouts.destination_saved` (the
activity-log part is covered) and nothing to engagement. Engagement already seeds the trigger
(`services/engagement/src/main/scala/io/eitheror/casino/engagement/config/Seed.scala:49,140`) and
`specs/014-engagement/spec.md:669` says "no fact here produces yet". `players` can verify a password
(`services/players/.../realm/KeycloakRealm.scala:130`, used by its own profile routes) but serves no
route another service may ask.

**Amends** spec 007 (FR-013, the save route, FR-025's facts); spec 008 (a password check `payouts`
may ask, or the decision that payouts calls the realm itself); spec 014 (the fact that fires
`bank_account_added`; the masked IBAN and holder name are personal, so the fact's shape needs the
`Personal` treatment).

**Recordings.** The save route's request body changed, so every recording that saves a destination
must be retaken at a later pin: "a destination is saved only in a name that matches the player's"
(both), "saving a destination with no name on the profile…", "setting a second destination as
default…", "deleting the default destination…", the two "not the player's own" and any request
scenario that first saves one. New ones: missing password, wrong password.

**Depends on** players (password verification), engagement (the event), player SDK/site (no bank
account screen exists yet).

### 3. A destination may be saved only by a verified player: `09384cb92` (#865, 2026-11-26), payout slice. Size S.

**ORIGINAL.** `PayoutDestinationRoutes.scala`: after the password check and the player read, the
create route answers 403 `KYC_NOT_VERIFIED` unless the player's `kyc_status` is `verified`, before
`PROFILE_INCOMPLETE` and the name match. The commit's reason: the Banking tab now shows from the
identity approval, earlier than full verification, so the route enforces it.

**MODULES.** `player/PlayerPayouts.scala` `saveDestination` checks known/erased, the IBAN, then the
names; `PlayerState.kyc` is already held (it gates requests in `request/Gates.scala`) but is not read
on save. `grep KYC_NOT_VERIFIED` over `services`, `specs`, `features`: no hit.

**Amends** spec 007 (FR-013). **Recordings:** a new one (unverified player refused); the retake of
item 2 covers the rest, and the driver's players must be verified before saving. **Depends on** the
kyc area for what "verified" is after its journey changes (#864, #873, #874 changed when an account
counts as verified); payouts reads only the status word from `casino.players`.

### 4. Pending withdrawal shown to a KYC agent rejecting a document: `740ca9443` (#878, 2026-11-27), withdrawal slice. Size S.

**ORIGINAL.**
- `BackofficePlayerRoutes.scala`: `GET /v1/casino/{brand}/players/{player}/kyc/pending-withdrawal`
  under the KYC roles (which cannot read the withdrawal history), answering
  `{pendingWithdrawal: {requestId, amount (major units), currency, createdAt} | null}`: the newest
  `PENDING_REVIEW` request.
- `casino/frontend/src/lib/kyc/pendingWithdrawal.ts`, `DocumentDecisions.tsx`, `KycReviewPage.tsx`,
  `PlayerDetailPage.tsx`: the reject dialog says "This player has a pending withdrawal of X. The
  withdrawal will not be cancelled."
- `casino/frontend/src/pages/WithdrawalRequestsPage.tsx`: a `PENDING_REVIEW` row whose `kycStatus`
  is no longer `verified` shows "Account no longer verified". The original's queue reads the
  player's live `kyc_status` (`WithdrawalRoutes.scala:1301, 1414`).

**MODULES.** The only operator read of one player's requests is `withdrawal-history`
(`api/PlayerEndpoint.scala:49-51`), admitted by `withdrawal.read`. No read for kyc roles; `grep
withdraw` over `services/backoffice/src/web/areas/identity` and `players/identity.tsx`: no hit, so no
warning. The queue's `kycStatus` is the status when the request was made
(`queue/WithdrawalQueue.scala:45`, from `RequestState.kyc`), so a row cannot show "no longer
verified"; only the detail page shows then and now
(`services/backoffice/src/web/areas/withdrawals/request.tsx:115-135`).

**Amends** spec 007 (FR-014, a read for the kyc permission, or the permission widened), spec 030 (the
identity area's reject dialog; the queue's marker), spec 009 if kyc is to serve it. **Recordings:**
a new route, a new recording; none retaken. **Depends on** kyc and backoffice.

### 5. RG restriction on a bonus claim: `00b12ae62` (#812, 2026-11-09), RG slice only. Size S.

**ORIGINAL.** Spec `257-bonus-claim-sequencing`. New `RgGate.scala`: `restriction(player, now)` is
`self_excluded` when the account status says so, else `cooling_off_active` when the flag is set or
`rg_cool_off_until` is in the future. Three callers: the deposit gate (`CasinoServiceMain.scala:555`,
which now names `self_excluded` as well as cooling off), game launch (`SessionRoutes.scala:279, 308`,
unchanged in effect) and, new, the claim gate (`ClaimGate.scala:42`): a claim by a restricted player
is refused `RG_RESTRICTED` with `rgReason`.

**MODULES.** Deposit and play already refuse both (`services/responsible-gambling/.../profile/Checks.scala:46-58, 68-77`).
Rewards asks nothing: `grep` for `excluded|restricted|responsible|/rg/` over `services/rewards/src/main`
finds only offer-exclusion rules, and no RG route admits `rewards`
(`services/responsible-gambling/.../api/Endpoints.scala:235-266` admit wallet, players, game-provider,
exchange).

**Amends** spec 011 (the claim's refusals) and spec 010 (which check rewards asks, and its ACL).
**Recordings:** RG has none; the claim's are the rewards area's. **Depends on** the rewards area,
which owns the rest of #812; this slice only matters once claim sequencing is ported.

## The original's specs 250 and 257 (both before the payouts pin)

- **257 withdrawal limits**: `15b4ce949` (#733, 2026-10-29), an ancestor of `e7d8f2de`; the payouts
  recordings were taken from a casino-service built at the pin precisely to include it
  (`tests/port/payouts/README.md`). **MODULES has it**: `limits/Limits.scala` (the original's
  arithmetic, weekly rolling 7 days checked first, monthly UTC calendar month),
  `limits/WithdrawalLimits.scala`, `api/ConfigEndpoint.scala`, `request/Refusals.scala:516-523`
  (`WITHDRAWAL_BLOCKED_WEEKLY_LIMIT` / `_MONTHLY_LIMIT` with the original's field names), five
  recordings. Declared divergences (spec 007 "Changes from the original"): per currency rather than
  EUR only, usage from payouts' own requests, nothing fails open. `85081b09d` (#745, pt strings) is
  UI, also pre-pin.
- **250 withdrawal lifecycle detail**: `3a8152752` (#682, 2026-10-23), an ancestor of `e7d8f2de`.
  **MODULES has most of it**, through spec 030 amendment Y3: the detail read
  (`api/OperatorEndpoint.scala:127-147`) answers the decisions with operator and time, every outcome,
  `transitions` (each state, when, by whom, so approval and completion times are distinct, which the
  original could not do), `bonusForfeited`, `forfeitedAmount`, `clawbackAmount`, `balancesAtRequest`,
  `restrictedAtRequest`; the player's history is `withdrawal-history`; the backoffice detail page
  acts on the request (`services/backoffice/src/web/areas/withdrawals/request.tsx`).
  **Not there (pre-pin gap, size S, amends 007/030):**
  - `balanceAfterReturn`: the wallet's real balance read when the amount is returned (cancel,
    reject, fail, reverse). MODULES shows the balance at the request beside the balance now.
  - `balanceAfterReservation`: stamped after the hold. MODULES can derive it only as balance at
    request less amount, which is wrong when a clawback applied.
  - `cryptoCurrency`, `payoutMethod`, wallet address on the detail read: `Payee` holds coin and
    method (`request/Payee.scala`) but `detail` answers only a saved destination's holder and last
    four.
  No recordings carry these (the operator's read is compared by `status` and `payoutStatus` only).

## Notable PRESENT findings

- **#798 terminal snapshot** (`2de797d91`): `request/Model.scala:71-81` (`TerminalRef` on `Opened`),
  `queue/WithdrawalQueue.scala:48-50`, `api/PlayerEndpoint.scala:149`. MODULES never joined live.
- **#765 deposit limits before the PSP** (`2e47376c2`):
  `services/players/src/main/scala/io/eitheror/casino/players/api/DepositRoutes.scala:44-58` asks
  kyc, the wallet's sums, then `may-deposit`, and only then opens the cashier on `ingest`; no answer
  is 503. `services/responsible-gambling/.../profile/Checks.scala:56-57` gates exclusion, break, then
  the limit with the original's rolling windows and `amount > limit − used`. `usedAmounts` is served
  to player and operator (`rg/api/Answers.scala:120`,
  `services/backoffice/src/web/areas/players/protection.tsx:193`).
  **One difference to settle, not a port item of mine:** the original's post-credit path now always
  records the deposit and, on a breach, opens an RG case (`type=deposit_limit`,
  `status=pending_review`, `trigger=system`) for an operator to review and refund
  (`DepositLimitChecker.recordPostCreditBreach`). MODULES' wallet asks `may-deposit` before crediting
  and refuses the deposit (spec 002 FR-022; spec 004 FR-021 makes the refusal final), and RG opens no
  case for it. That was decided before this commit, but the original has since moved the other way
  for money already captured; the wallet and merchant areas should say what happens to a captured
  payment the wallet refuses, and whether RG should open the case.
- **#766 / #768 pending limit changes applied** (`edc4f334a`, `1277f9c4d`): the original had never
  applied one until 2026-11-04. `services/responsible-gambling/.../timers/Timers.scala:43-51`
  (`PendingTimer`) and `:113-116` (a timer per `PendingStaged`, set from the profile's events);
  spec 010 drops `rg-pending-apply` by name. The original applies on an hourly tick, MODULES at the
  instant.
- **#926 payout calls authenticated** (`3dcf42677`):
  `services/psp-gateway/.../api/WithdrawalsEndpoint.scala:14, 36` and `PspEndpoint.scala:16` admit
  `payouts` by identity; the outcome route is a grant (spec 007 "Changes from the original").
- **#753 withdrawal_failed in major units** (`f0c6229d8`):
  `services/engagement/.../events/Events.scala:73-74`.

## Seen, and another area's

- `d31dcc46d` (#852): Gigadat's withdrawal webhook reads `?transaction=`, not `?transactionId=`
  (`services/psp-gateway/internal/gigadat/webhook.go`): psp-gateway.
- `aeae4e4ee` (#842): the payments backoffice routing tree shows a withdrawal chip per terminal:
  merchant UI.
- `3ac774055` (#815): per-brand deposit min/max added to the same pre-PSP preflight #765 created
  (`DepositPreflightRoutes.scala`): merchant/players (MODULES has
  `services/backoffice/src/web/areas/payments/deposit-bounds.tsx`).
- `4a0883500` (#769): the turnover multiplier at deposit, and the player `turnover-override` route's
  validation, which lives in the original's `WithdrawalRoutes.scala`: wallet.
- The kyc run of 2026-11-26/27 (#864, #866, #873, #874, #868) changes when a player is `verified`,
  which is the word payouts' identity gate reads: kyc.

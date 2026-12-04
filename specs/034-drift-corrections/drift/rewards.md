# Drift: rewards (pin `7630feb0`, 2026-11-02 → `origin/main`)

27 commits classified (`rewards.tsv`): 6 PORT, 6 PRESENT, 3 UI, 12 NA, 0 UNSURE.
MODULES counterpart: `services/rewards/` (spec 011). Paths below are relative to
`services/rewards/src/main/scala/io/eitheror/casino/rewards/` unless they start elsewhere.

## PORT

### 1. Bonus claim sequencing for the daily deposit ladder — #812 `00b12ae62` (with #814 `42053c9d3`, #816 `2e2bcb22a`) — L

**Original** (its spec `specs/257-bonus-claim-sequencing/`, contracts `casino-api.md`, `crm-events.md`,
`unclaimed-grant-expiry.md`):
- Offer gains `prerequisiteRole` and `claimCutoffLocalTime`; create/edit refuse `prerequisite_role_invalid`,
  `prerequisite_cycle`, `claim_cutoff_local_time_invalid`; delete, deactivate or role change of an offer others
  depend on is `409 offer_has_dependents` unless `?force=true`.
- Brand timezone on the brand config (`timezone_invalid`).
- A claim gate at `/select` and again at activation, in the order RG → deadline → prerequisite:
  `RG_RESTRICTED` (self-excluded, cooling off), `CLAIM_DEADLINE_PASSED` (also expires the grant),
  `PREREQUISITE_UNMET`. An operator's manual grant skips only the prerequisite. The gate reads the rules
  snapshotted on the grant.
- Unclaimed (AVAILABLE/PENDING) grants past their deadline expire within the hour; never claimable from the
  deadline instant.
- Player `/state` gains `grants[]` on every shape (the `active` one too), each with `claimability`
  (`claimable | locked | pending`, reason, detail) and `claimDeadlineAt`; the operator's per-player list gains
  `claimability`, `claimDeadlineAt`, `activatedAt`. `/select`'s `expiresAt` becomes the earlier of the claim
  window and the deadline.
- Events to Customer.io and Kafka: new `bonus_claimed`, `bonus_unclaimed`, `bonus_activated`, `bonus_paused`,
  `bonus_resumed`; every bonus event carries grant id, offer role, offer name, type, expiry; `bonus_cancelled`
  carries a reason (`expired` for unclaimed expiry). `bonus_granted` keeps its trigger (activation).
- Key files at `origin/main`: `substrate/casino-service/.../ClaimGate.scala`, `ClaimContext.scala`,
  `LadderClock.scala`, `RgGate.scala`, `ExpireUnclaimedRoutes.scala`, `BonusGrantService.scala`,
  `BonusRoutes.scala`, `OfferRuleSnapshot.scala`, `BrandConfigRoutes.scala`;
  `starter-packs/casino/functions/{unclaimed-grant-expiry,notify-bonus,export-bonus}/`;
  `shared/json-schemas/casino.bonus_{activated,claimed,unclaimed,paused,resumed}.v1.schema.json`.

**MODULES**: none of it. Searched `services/rewards`, `services/engagement`, `contract`, `features/rewards`,
`sdk/player`, `services/player-site`, `services/backoffice` for prerequisite, cutoff, the three reasons, the five
event names and claimability: no hit. `eligibility/Evaluator.scala` has thirteen rules and no RG rule;
`offers/Model.scala` has neither field; `/state` (`specs/011-rewards/contracts/routes.md`) lists
`activeBonuses` only when active; `contract/.../facts/Others.scala:159` `BonusGranted` has no role;
`facts/Facts.scala:26-32` publishes nothing for a selection, deselection or switch.
`player/PlayerRewards.scala:55` refuses a second pending selection as `ACTIVE_BONUS_CONFLICT`: check that
against the ladder (the original's FR-010) when porting.

**Amends**: 011 (offer fields, gate, clocks, state and list shapes, facts), 001 (`casino.rewards` families),
014 (five new Customer.io events and the enriched fields), 030 (offer editor, claimability on the player's
rewards), 027 when the SDK gains rewards. The brand's timezone and the RG state are other services'
(`players` brand config; `responsible-gambling`): rewards needs a read or a fact for each.

**Recordings**: retake. `/state`, the offer JSON and the operator's per-player list gain fields, so the
recordings touching them change; new scenarios exist to record (the original's e2e scenario 30, Playwright
56/57). #814 is the note that `bonus_claimed`/`bonus_unclaimed` carry no amount.

**Depends on**: engagement, players (timezone), responsible-gambling (gate), backoffice, wallet (the
paused/resumed events follow the wallet's primary switch and promotion).

### 2. Webhook-sized bonus-funds grants from Customer.io — #802 `dc7e4d410` — L

**Original** (its spec `specs/261-webhook-sized-bonus-grant/`): an offer with `amountSource: "webhook"`
(only no-deposit bonus funds, `maxBonusValue` required: `amount_source_requires_no_deposit_bonus_funds`,
`max_bonus_value_required`) takes each grant's amount from the `grant_bonus` body (major-unit decimal, at
most two places: `invalid_amount`, `amount_above_max`), requires `delivery_id` (`delivery_id_required`),
deduplicates per player and `delivery_id` (`alreadyProcessed`), is not subject to the per-offer
already-claimed short-circuit (repeat sends grant again, bounded by max claims and max concurrent),
refuses a differing `currency` (`currency_mismatch`), accepts `role` in place of `offer_id`
(`role_not_found`), records `delivery_id`, `amount_source`, `campaign_id` on the grant, and answers the
granted amount. Ordinary offers still ignore the amount. `bonus_granted`/`bonus_cancelled` to Customer.io gain
`role` and `payload_type`. Files: `CustomerIOWebhookRoutes.scala`, `BonusRoutes.scala`,
`BonusGrantService.scala`, `tl/runtime/capabilities/customerio_dispatch/`,
`tests/e2e/scenario261_webhook_sized_grant_e2e_test.go`.

**MODULES**: `api/CampaignEndpoint.scala:89-121` takes `{offerId, role?, currency?}`, sizes from the offer or
the wallet's last deposit, and answers `alreadyProcessed` whenever the player holds a claim of the offer.
No `amountSource` on the offer (`offers/Model.scala`, `offers/Bodies.scala`). Spec 011 FR-022 ("MUST size a
deposit match from the wallet's facts, never from the caller") and spec 014 FR-019 state the old rule, which
still holds for ordinary offers. `role` alone happens to resolve (`CampaignEndpoint.resolve`, empty offer id
falls back to the role) but an unknown role answers `offer_not_found`, not `role_not_found`.

**Amends**: 011 FR-001/002/022, 014 FR-018/019, 001 (fact fields `role`, `payloadType`), 030 (offer editor:
amount source, "Maximum amount").

**Recordings**: new ones for the webhook-sized scenarios; existing `grant_bonus` recordings stay valid (the
original's SC-004 says ordinary grants are unchanged on the wire), but outbound `bonus_granted` gains two
attributes, which engagement's recordings would show.

**Depends on**: engagement (webhook body: `amount`, `delivery_id`, `campaign_id`, `role`). Shares the
"role on the grant" need with item 3.

### 3. `revoke_offer` webhook action — #758 `bbf54e24d` — M

**Original**: Customer.io can cancel a player's AVAILABLE and PENDING grants by `role` or `reward_id`
(`{"revoked": n}`; `player_not_found`, `role_not_found`, `revoke_failed`; a known role with no grant is
`revoked: 0`). The grant moves to CANCELLED with reason `revoked_by_crm`, a pending one clears the player's
selection, ACTIVE grants are untouched. A grant so revoked is not a claim of its offer (max claims,
exclusions), so the offer can be re-targeted. `AVAILABLE → CANCELLED` joins the transition table. The role a
grant was targeted under is stored on it; `target_offer` now answers `reward_id`. `bonus_cancelled` carries
`reason`, `reward_id`, `role`. The operator's history shows `revokedBy`. Files: `CustomerIOWebhookRoutes.scala`
(`handleRevokeOffer`), `EligibilityEvaluator.scala` (`crmRevoked`), `BonusTargetingService.scala`,
`substrate-rewards-model/.../RewardStatus.scala`, `notify_bonus.tl`.

**MODULES**: `reward/Transitions.scala:42` has `Available -> Set(Pending, Expired, Active)`;
`api/CampaignEndpoint.scala` has `target` and `award` only, and `target` answers `{ok: true}` with no reward
id; `services/engagement/.../api/WebhookEndpoint.scala:30` admits `grant_bonus`, `send_message`,
`target_offer`. A reward does not store a role. No hit for `revoke_offer` or `revoked_by_crm` anywhere.

**Amends**: 011 FR-009 (table), FR-005 (what counts as a claim), FR-022 (a third campaign route, the target's
answer), FR-027 (`bonus_cancelled` reason); 014 FR-018 (the action); 030 (a "cancelled by CRM" mark).

**Recordings**: `target_offer`'s answer gains `reward_id`; new recordings for the revoke. The original has no
Go e2e for it (unit: `CustomerIOWebhookRoutesSpec`), so the rewards driver would record it.

**Depends on**: engagement.

### 4. Free rounds the provider reports finished are finalised — #810 `b8b9491b4` — M

**Original**: PG Soft through ST8 reports a whole free-spins batch as one round, so a grant stalled at 1 of N
and held its winnings until expiry. `substrate/casino-service/.../FreeSpinsProviderReconciler.scala` polls
ST8 `bonus/get` every 2 minutes for partly played grants (1 ≤ used < count, provider status live) and, once
ST8 has said `finished` for 5 minutes (so late round settlements land first), marks the grant
`provider_status=finished`, which the finaliser treats as due whatever the deadline.

**MODULES**: same stall. A round is counted once per `round_settled` (`reward/Settlement.scala:80-88`), the
reward finalises at `played >= count` or at the `rounds-` timer (`reward/Clocks.scala:93`), and
`steps/FreeRounds.scala` polls the provider only while the create is `processing`, then rests in `Live`.
No hit for `finished` as a provider status. The provider read exists (`GET …/bonuses/{grantId}`,
`clients/GameProvider.scala`). MODULES pays a round that settles after finalisation (FR-024), so the grace
matters less here, but the finalisation itself is not triggered.

**Amends**: 011 FR-023/FR-024 (a third way to finalise), 003 if game-provider must surface `finished`, 020
(the simulator needs a batch-as-one-round game and a `finished` status; the original changed `tests/fake-st8`).

**Recordings**: no wire change to rewards' routes; a new scenario against the simulator.

**Depends on**: game-provider (bonus status), game-provider-simulator.

### 5. Resume an interrupted free-rounds finaliser — #846 `bd455ce3a` — S

**Original**: `award_bonus` now writes the claim first (`award_state pending_wallet`), calls the wallet, marks
it paid, and a retry probes the wallet to tell paid from unpaid; the finaliser stamps `expired_at` and
resumes a grant left `expired` by an interrupted run. Before, players were paid twice or grants sat unpaid.
Files: `tl/runtime/capabilities/{award_bonus,finalize_free_spins_grant,credit_real_balance}/`,
`finalize_expired_free_spins_grant.tl` (version 3).

**MODULES**: the first two rules hold. `Reward.roundSettled`/`finalise` persist `FreeRoundsFinalised` before
any payment (`reward/Reward.scala:113-136`); the payment is a `WalletStep` whose `start` is the atomic claim,
keyed `<reward>/<step>`, retried without end (`steps/WalletStep.scala`); winnings as restricted funds open
their own reward before the award (`steps/Wiring.scala:126-140`). On the round path an interruption between
the persist and the step is repaired by the round's redelivery (`AlreadyCounted` answers `finalPayment`,
`Reward.scala:117-119`).

The hole is the expiry path. `ClockTimer.due` (`reward/Clocks.scala:159-161`) calls `Reward.finalise`, which
persists the finalisation and `CLOSED`, then starts the payment. If the start does not happen (a crash, or
`WalletSteps.unwired` just after start-up, which throws on purpose so the timer "runs again"), the retry
reaches `Clocks.onDue`, which answers `Idle` for a reward no longer `ACTIVE` (`Clocks.scala:93`), and
`RewardClocks` has deleted the timer on `FreeRoundsFinalised` (`Clocks.scala:74`). `Reward.finalise` would
re-answer the payment (`Reward.scala:133`), but nothing calls it. The winnings are then never paid and
nothing reports it.

**Fix shape**: let a due `rounds-` timer on a finalised reward re-answer the payment, or start the payment
from a consumer of `FreeRoundsFinalised` instead of from the caller. A test in `it/SettlementItSuite`.

**Amends**: 011 FR-024/SC-003. **Recordings**: none. **Depends on**: nothing.

Related, #775 `bd480c0d7` (alert on stuck free-spins grants) is classed NA: it is a Prometheus watch over the
original's unretried payout. With the hole above closed MODULES has no such state by construction; whether an
operator signal for a `WalletStep` that never succeeds is wanted is an operations question, not a port.

### 6. Free-rounds winnings in the operator's wagering column — #804 `6393149d4` — S

**Original**: the free-spins summary on a bonus row gains `wageringMultiplier` and `winningsDestination`
(`BonusRoutes.freeSpinsSummaryJson`), so the Bonuses page shows "won so far, held until spins finish, then
N× wagering / paid as real money" in place of "n/a"; the search matches the free-spins grant id (the id ST8
knows). The rest is the original's front ends (structural sharing so polled lists do not re-render).

**MODULES**: search is PRESENT (the reward id is the provider's grant id and `reads/RewardsView.scala:122`
searches it). The list's free-rounds part (`api/RewardLists.scala:91-97`) has `winnings` but neither the
multiplier nor the destination (`GET /{rewardId}` has the multiplier, not the destination). Backoffice: the
player's rewards tab shows winnings (`services/backoffice/src/web/areas/players/rewards.tsx:36-38`); the
brand list's wagering cell shows "none" for free rounds (`areas/rewards/list.tsx:57-60`).

**Amends**: 011 `contracts/routes.md` (`GET /reward-grants` item), 030 (the two wagering cells).
**Recordings**: the list answer gains two fields in `freeSpins`; parity translation only. **Depends on**: backoffice.

## Notable PRESENT

- **#770 max_stake whole cents**: `offers/Model.scala:58` and `clients/Wallet.scala:16` are `Option[Long]`;
  `offers/Bodies.scala:20` lists `maxStake` among the amount fields refused as decimals (FR-032) and its `long`
  reader (`:38-39`) takes integral numbers only. A negative value is not refused there (the original refuses
  below 0): a nit, not a port.
- **#774 one count per round, retried on failure**: `reward/Settlement.scala:82`, `reward/Reward.scala:113-124`,
  `consumers/RoundsConsumer.scala:26-31`.
- **#834 registration bonus code** (orig spec 262), backend: `player/PlayerRewards.scala:74-93` (a code for an
  offer already held makes no second reward), `services/attribution/.../inputs/Registrar.scala:26-37` (a
  registration code binds when no tag does, a tag wins), `services/players/.../facts/Consumers.scala:110`
  (the pending code is cleared once entered, so it is not replayed at every login as the original's was).
  UI gap: `sdk/player` carries `pendingBonusCode` in the login shape (`core/shapes.ts:119`) and has no
  code-entry behaviour (spec 027 "not carried in this slice"); the replay after login belongs to the spec
  that adds rewards to the SDK.
- **#773 bonus report reads real grants**: `services/reporting/.../intake/Grant.scala` builds grants from
  `casino.rewards` facts (reporting's area).
- **#753 major units at the Customer.io boundary**: `services/engagement/.../events/Amounts.scala:7`
  (engagement's area).
- **#769 deposit turnover multiplier**: `services/wallet/.../entity/WalletEntity.scala:255`,
  `config/BrandConfigEntity.scala:65` (wallet's area; deposit turnover, not bonus wagering).
- **#847/#848 expiry of grants the daily pass skipped**: NA as machinery, and the rule holds: each reward has
  its own timer and the forfeit names the wallet record by the reward id (`reward/Clocks.scala:84-92`). Spec
  019's migration must open legacy grants with their deadlines, or no timer exists for them.

## Cross-area notes

- #762 (kyc `awaiting_deposit`): the original stamps the player when a no-deposit bonus is granted. If kyc
  ports it, `bonus_granted` must say the grant was no-deposit; today it carries `offerType` only.
- #776 (fake-st8 trailing zero credit, all-spins-lose scenario): test only, worth mirroring in the simulator's
  scripts (spec 020).
- Items 1, 2 and 3 all need the role on the reward and on the facts; do that once.

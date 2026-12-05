# Drift: engagement, reporting, public API, support agent, audit, and the two front ends

ORIGINAL is read at `origin/main` (`3eac7e33a`, 2026-12-04). Pins used: `7630feb0` for engagement,
public-api, support-agent, audit; `838c7113` for reporting. For the front ends I classified every
commit after `7630feb0` that touches `casino/frontend`, `payments/frontend`,
`casino/backoffice-bff` or `tools/casino-player-frontend-next` (the player site lives there, not
under `casino/`). Spec 030 names no commit: its parity inventory is dated 2026-11-11 and its
route check 2026-11-15; spec 027 names none. Rows before those dates say so where it matters.

No commit after the pins touches `substrate/push-gateway`, `substrate/casino-read-model`,
`substrate/substrate-audit`, `casino/public-api` (beyond a dev dependency), the support agent
(`starter-packs/casino/agent`), or the reporting, dashboard, day-end, dispute or compliance routes
(apart from #773, inside the reporting pin). Those four services have nothing to port.

78 commits classified: 10 PORT, 3 PRESENT, 14 NA, 1 UNSURE, 50 UI (17 of them need work on a
screen MODULES has).

## PORT

### 1. Bonus lifecycle events to Customer.io (original spec 257, #812 `00b12ae62`; attributes from #758, #802)

- **ORIGINAL**: `starter-packs/casino/functions/notify-bonus/notify_bonus.tl` (v7),
  `tl/runtime/capabilities/customerio_dispatch/handler.go` (`dispatchSingle`, `crmReason`,
  `isBonusEvent`), `substrate/casino-service/.../CrmService.scala` (`CrmEvent`, now 37 values),
  `CustomerIOConfigRoutes.scala` (`bonusOfferSeed`, `bonusEventSeed`), contract in
  `specs/257-bonus-claim-sequencing/contracts/crm-events.md`.
  New events `bonus_claimed`, `bonus_activated`, `bonus_unclaimed`, `bonus_paused` (with
  `replaced_by_reward_id/offer_role/offer_name`), `bonus_resumed` (with `previous_*`). Every bonus
  event gains `role`, `offer_name`, `payload_type`, `expires_at`. `bonus_cancelled` gains `reason`
  mapped to `expired | removed_by_admin | cancelled_by_player | forfeited_on_withdrawal |
  revoked_by_crm`, and now fires for an expired grant. Each is deduplicated on the reward event's
  id. Five new triggers with seed data.
- **MODULES**: `services/engagement/.../events/Events.scala:76-86` sends `bonus_granted`
  (`bonus_name`, `amount`, `currency`, `reward_id`), `bonus_cancelled` (`bonus_name`, `amount`,
  `currency`) and `wagering_requirement_met` (`bonus_name`) only; `GrantExpired` tracks nothing.
  `config/Seed.scala:17-50` holds 32 triggers. The contract has no fact for claimed, unclaimed,
  paused or resumed (`contract/.../facts/Others.scala:158-200`).
- **Amends**: spec 014 (FR-006, FR-026); spec 011 for the facts.
- **Size**: M in engagement, once rewards publishes the facts.
- **Recordings**: yes. The bonus tracks change shape and five events are new, so the engagement
  recordings that carry bonus tracks (`TestScenario21_*`, `TestScenarioFreeSpinsPlay_CustomerIOGrant`)
  are retaken; `seeded` becomes 37.
- **Depends on**: rewards (claim sequencing itself, #812's backend).

### 2. Webhook action `revoke_offer` (#758 `bbf54e24d`)

- **ORIGINAL**: `CustomerIOWebhookRoutes.scala` `handleRevokeOffer`: cancels the player's AVAILABLE
  and PENDING grants by `role` or one by `reward_id`; `200 {"revoked": n}`; `422 player_not_found`,
  `role_not_found`, `revoke_failed`. `target_offer` now answers `reward_id`. Revoked grants do not
  count against later eligibility.
- **MODULES**: `services/engagement/.../api/WebhookEndpoint.scala:30` admits `grant_bonus`,
  `send_message`, `target_offer`; anything else is `unknown_action`. `clients/Rewards.scala` has
  `target` and `award` only. No `revoke` under rewards' `reward-campaigns`.
- **Amends**: spec 014 (FR-017 to FR-019), spec 011.
- **Size**: S in engagement (one relay), M with the rewards route.
- **Recordings**: new wire shape; record the action on the original.
- **Depends on**: rewards.

### 3. Webhook-sized grants (original spec 261, #802 `dc7e4d410`)

- **ORIGINAL**: `CustomerIOWebhookRoutes.scala` `GrantRequest`, `grantResolvedOffer`: `grant_bonus`
  reads `amount`, `currency`, `delivery_id`, `campaign_id`; `role` may stand in for `offer_id`; an
  offer with `amount_source = webhook` is sized by the request up to `max_bonus_value`, replays by
  `delivery_id` answer already-processed, and refuses `delivery_id_required`, `invalid_amount`,
  `amount_above_max`, `currency_mismatch`.
- **MODULES**: `WebhookEndpoint.scala:62-65` requires `player_id` and `offer_id` and relays
  `offerId`, `role`, `currency`; the amount and delivery id are dropped.
- **Amends**: spec 014, spec 011. **Size**: S in engagement, M in rewards.
- **Recordings**: changed request and refusal shapes; retake `TestScenario21_*` grant paths.
- **Depends on**: rewards; the backoffice offer form (amount source).

### 4. `bank_account_added` (original spec 261-bank-account-added, #799 `0c138cddf`)

- **ORIGINAL**: `PayoutDestinationRoutes.scala`: adding a destination requires `currentPassword`
  (`400 INVALID_PASSWORD`), tracks `bank_account_added` (`account_name`, `masked_iban`), and writes
  an activity event.
- **MODULES**: trigger and seed exist (`config/Seed.scala:49,140`; spec 014 FR-026 says "no fact
  here produces" it). Nothing tracks it.
- **Amends**: spec 014, spec 007. **Size**: S. **Recordings**: one new track. **Depends on**:
  payouts (the fact and the password check).

### 5. `kyc_awaiting_deposit` (original spec 260, #762 `0f6771cc4`, CRM side)

- **ORIGINAL**: `CrmService.scala` dispatches `kyc_awaiting_deposit` (`doc_type`) when a
  payment-method document is uploaded before a first deposit.
- **MODULES**: seeded (`Seed.scala:27`), never tracked. **Amends**: 014, 009. **Size**: S.
  **Recordings**: one new track. **Depends on**: kyc (the awaiting-deposit state).

### 6. Language on sends (#841 `a55cb9428`)

- **ORIGINAL**: `CrmService.sendEmailAddressVerification(…, language)` and
  `sendEmailAddressVerificationFor`; `customerio_dispatch/cio_client.go` lifts `language` out of
  `message_data` to the request's top-level field. Registration derives the language from site
  locale, then browser, then country.
- **MODULES**: `clients/Crm.scala:109-114` sends `message_data` whole and no `language`;
  `profile/Attributes.scala:10` sends none on identify. Spec 014 FR-013 states this as a
  divergence ("no fact carries one"), but `player_registered` and `player_profile_updated` now
  carry `language` (`contract/.../CasinoPlayers.scala:35,89`), so the stated reason has gone and
  MODULES would repeat the bug #841 fixed (German players mailed in English).
- **Amends**: spec 014 (FR-008, FR-013). **Size**: S. **Recordings**: identify and send bodies
  change. **Depends on**: players (deriving the language at registration).

### 7. `kyc.verified` push signal (#871 `22ecdd01f`)

- **ORIGINAL**: `NotificationService.publishKycVerifiedSignal`,
  `tl/runtime/capabilities/kyc_status_rollup/push.go`: envelope kind `kyc.verified` on
  `platform.push.envelope`; `POST …/kyc/celebration-seen`.
- **MODULES**: `channel/Frames.scala:36-37` knows one signal, `inbox.changed` (FR-022).
- **Amends**: spec 014 (FR-022), 009, 027. **Size**: S. **Recordings**: new signal frame.
  **Depends on**: kyc, and a player-site KYC slice (not carried in 027).

### 8. Which agents have a player open (#857 `306a9dc3b`)

- **ORIGINAL**: `AgentViewingRegistry.scala`, `BackofficeAgentViewingRoutes.scala`
  (`PUT/DELETE /v1/casino/backoffice/{brand}/viewing/{player}`, `GET …/viewing`),
  `casino/frontend/src/hooks/useAgentViewing.ts`, `components/player/AgentViewers.tsx`. #869's
  review queue claims a player through the same registry.
- **MODULES**: nothing in `services/backoffice`, `services/backoffice-state` or engagement's
  presence (which is players online, not operators on an account).
- **Amends**: spec 030 (new capability; fits `backoffice-state`). **Size**: M. **Recordings**:
  none (an in-memory registry; write features). **Depends on**: kyc for "who decided first".

### 9. The game named on activity rows and exports (#763 `28455497f`, #764 `faa6a4239`)

- **ORIGINAL**: `PlayerProfileRoutes.scala`, `PlayerRoutes.scala`, `RoundGames.scala`: a `game`
  column appended to both CSV exports and a game on bet, win, rollback and loss rows.
- **MODULES**: `services/players/.../reads/ActivityView.scala:63-72` writes "Bet", "Win", "Round
  settled: …" with no game; `api/ProfileRoutes.scala:385-389` CSV has no game column. `BetPlaced`
  already carries `gameId`.
- **Amends**: spec 008. **Size**: S. **Recordings**: CSV header and row JSON change.
- **Note**: inside the reporting pin, but activity is players', so it belongs to that area's list.

## UNSURE

### Operator investigation MCP server (original spec 258, #761 `bd231fd71`; #883, #893 follow)

- **ORIGINAL**: `casino/operator-mcp/` (TypeScript, 23 read-only tools, operator's own token
  forwarded, every call audited 30 days), `docs/operator-assistant/reference/`.
- **MODULES**: no counterpart. Spec 030 cites 258 as the reason for its investigation view and
  puts only "an operator assistant inside the backoffice (258 phase 2)" out of scope; phase 1 is
  not mentioned.
- **Settles it**: a decision whether operators keep an MCP surface after cutover (ankka serves MCP
  endpoints per service) or the investigation view replaces it. If kept: L, a spec of its own.

## UI commits that need work on a screen MODULES has

Backend for each belongs to the service in brackets; I report the screen only.

| Commit | Screen in MODULES | Missing | Size |
|---|---|---|---|
| #869 `86e3be528` | `backoffice/src/web/areas/identity/queue.tsx`, `players/identity.tsx` | the one-player-at-a-time review screen with claim, skip, approve gate [kyc] | L |
| #757 `b0d293f51`, #819 `527372c4f` | `players/games.tsx` | names, sessions, share, type split, top 3 wins [players P9] | M |
| #813 `6014bf712` | `payments/deposits.tsx` | held surplus, "To refund", record refund [merchant] | M |
| #812 `00b12ae62` | `rewards/offers.tsx`, `configuration/brand.tsx` | prerequisite role, claim cutoff, brand timezone, claimability [rewards] | M (in PORT 1's row) |
| #762 `0f6771cc4` | `players/identity.tsx` | awaiting-deposit status, move to review, address-changed badge [kyc, players] | S to M |
| #752, #862, #861, #875 | `identity/kyc.ts:79`, `players/identity.tsx:67-90` | the 22 reasons, `no_deposit_made`, a note on Other, the replacement question [kyc] | S each |
| #868 `f7f756ab9` | `web/actions/index.ts:156-157` | approve a rejected, reject an approved document [kyc] | S |
| #878 `740ca9443` | `players/identity.tsx`, withdrawals | pending-withdrawal warning [payouts] | S |
| #855 `a8b87010e` | `configuration/brand.tsx:163-213` | per-scheme withdrawal minimums [payouts] | S |
| #838 `e1ace1578` | `configuration/brand.tsx`, `sdk/player/src/site.ts:23` | operator-set presets; the SDK's are the site's by design, so decide first | S |
| #802, #758 | `rewards/offers.tsx`, `players/rewards.tsx` | amount source; revoked-by-CRM mark [rewards] | S |
| #804 `6393149d4` | `rewards/list.tsx:46-50` | winnings and grant-id search on the brand-wide list [rewards] | S |
| #844 `746285885`, #832 `7a2150d19` | `payments/deposits.tsx:73-76,223-231` | Method column; operator-only PSP error detail [merchant] | S each |
| #849 `bd76fbeb4` | `sdk/player/src/core/schemes.ts:164` | `BLIK` in `identitySchemes` | S |
| #788 `b795f2009` | `services/player-site/src/router.tsx` | open the deposit from the provider's deposit link (before the site pin; may be deliberate) | S |

## Notable PRESENT

- **#753 amounts in major units at the CRM boundary**: `engagement/.../events/Events.scala:74-83,135`
  with `events/Amounts.scala` (`HALF_UP`, two decimals); limits at `Events.scala:100-102`.
- **#773 bonus report and dashboard read real grants**: `reporting/.../api/Reports.scala:241-256`
  over `reads/Grants.scala`; feed at `api/Dashboard.scala:214-220`.
- **#867 and #926 (backoffice part) document proxy**: `backoffice/src/server/composite/document.ts`
  streams kyc's bytes to a signed-in operator and follows no address (030 FR-031, kyc K5).
- **#754 manager tags**: `backoffice/src/web/areas/players/tier.tsx` (players P7).
- **#815 deposit bounds, #769 whole multiplier**: `payments/deposit-bounds.tsx`,
  `configuration/brand.tsx:164`.
- **Player SDK**: #822 provinces and #829 phone (`sdk/player/src/core/schemes.ts:76-160`), #831
  PayID (`:162`), #852 profile prefill (`:211-226`), #787 trusted client address
  (`sdk/player/src/server/context.ts:21-29`), #841's browser language (`sdk/player/src/language.ts`).

## Not carried on the player site (spec 027, "Not carried in this slice")

#872, #880, #881, #879, #865, #877, #882 (KYC in My Account), #871's celebration, #853 and #809
(Banking tab), #806 (bank account form), #855 (withdrawal form), #834 (bonus code), #765 (limits),
#839, #818 (content), #803 (consent). None is PORT today; all return when those slices are specified.

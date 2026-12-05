# affiliates-security: drift since the pins

ORIGINAL read at `origin/main` (`3eac7e33a`, 2026-12-04). Pins: attribution `a78decf1` (2026-10-26),
programme `7630feb0` (2026-11-02), security and leftovers from `21da61f0` (2026-10-09).
O = `~/Documents/projects/eitheror/eitheror-platform`, M = `~/Documents/projects/eitheror/ankka-modules`.

## Call out first: holes of a class the original has closed

1. **Client-chosen IP (X-Test-IP, #787, `79d08a29f`). PORT, S.** `M/services/players/src/main/scala/io/eitheror/casino/players/clients/Geo.scala:27-31`
   is the original's pre-fix `resolveClientIp`, and says so: `x-test-ip` from any caller, then the *first*
   `x-forwarded-for` entry, then `x-real-ip`. It feeds the registration's network and country
   (`api/RegistrationRoutes.scala:163-164`), the sign-in country check (`api/SessionRoutes.scala:136`), the
   session's recorded address (`SessionRoutes.scala:112`) and the public geo lookup (`api/Endpoints.scala:449`).
   A player picks their own country. The original now ignores `X-Test-IP` unless
   `CASINO_TRUST_TEST_IP_HEADER=true`, prefers `X-Real-IP`, then the *last* forwarded entry
   (`O:substrate/casino-service/src/main/scala/io/eitheror/casino/ClientIp.scala`). MODULES' own SDK already
   knows the right end (`M/sdk/player/src/server/context.ts:21-30`). Same first-entry read, not touched by #787
   in the original either: `M/services/ingest/.../shape/Shape.scala:25` (the PSP's customer IP) and
   `M/services/attribution/.../api/TrackEndpoint.scala:65,110` (a click's address digest; the click body's
   `country` and `ip` are also taken from the caller). Amends spec 008; no recording changes (headers only).
2. **Operators' realm has no lockout (#890, `e733bff55`). PORT, S.** `M/brands/_realm/eitheror-operators.json`
   carries no `bruteForceProtected`, `failureFactor`, `eventsEnabled` or `eventsExpiration`. The original's
   `eitheror-operators.json` has the lockout block and, since #890, `eventsExpiration: 7776000` (90 days);
   #890 followed a 2026-12-01 attack on a realm. `M/brands/_realm/casino-template.json` differs from the
   original's by exactly that one `eventsExpiration` line; its README says to copy the template again when
   the original changes it. Amends spec 001.
3. **Any service of the project is admitted on service routes (#928, audit A3, `3eac7e33a`). PORT (hardening), M.**
   The original's hole was a twin API with no caller authentication, open to every pod; the fix names the
   callers. MODULES is closed to the first half: callers are authenticated by certificate. It is not
   named-callers-only: `Routes.service()` is `Callers.anyInProject` (`M/contract/.../access/Routes.scala`,
   spec 001 `contracts/routes.md:37`, by design), used at 17 sites, among them the whole of wallet's
   `ServiceEndpoint` (bets, wins, awards, adjustments, holds: `M/services/wallet/.../api/ServiceEndpoint.scala:51`),
   kyc, exchange, support-agent, engagement's send and attribution's erasure. ankka's docs
   (`deploy/web-hosting.md`) say a call a web-hosted process makes is seen as that service, so the
   internet-facing `backoffice` and `player-site` processes are admitted by those ACLs. 40 other sites
   already name callers (`serviceOf`, `playersOnly`, `Identities.*`). The port is to name them everywhere.
   Amends spec 001 (route classes). No wire change.

## The 2026-12-03 audit document

It is not in `origin/main`: nothing under `docs/` or `specs/` holds it (`docs/e2e-coverage-audit.md` and a test
comment only mention the date; `docs/operational-risk-register.md` item 8 is "no independent security
audit cadence"). Finding ids are known only from commit subjects: **A3** (#928, fixed) and **H18** (branch
`origin/fix/h18-reconcile-captured-timeout`, `3ac726868`, not merged: payment sweeps outlive the 20 s
request timeout and nothing alerted; a payments-area item). #926 closes "the act-today findings" without
ids. What the commits show:

| Finding (as the fix describes it) | Fixed in ORIGINAL | Bears on MODULES |
|---|---|---|
| psp-gateway service routes (authorize, capture, hpp/initiate, callback, terminals, payouts) served to the internet with no caller check | #926: `X-Internal-Secret` per caller, ingress publishes only webhooks and checkout | Closed by construction: `PspEndpoint` is `Identities.merchant`, withdrawals `Identities.payouts`, outcomes `paymentsOperator`; only `WebhooksEndpoint` and `CheckoutEndpoint` are public (`M/services/psp-gateway/.../api/`) |
| psp simulator completes a payment for anyone, on in production | #926: `PSP_SIMULATOR_ENABLED` | NA: MODULES psp-gateway has no simulator routes |
| Player-site KYC proxies (`/api/kyc-upload`, `/api/kyc-view`) fetch any URL for anyone | #926: only signed URLs on the document store's origin | Closed: no proxy; kyc signs PUT/GET links for object names it chose, per player (`M/services/kyc/.../api/DocumentRoutes.scala:26-87`), player-site has no server routes |
| Backoffice `/kyc-doc-view` served to anyone (and, #867, fetched any address) | #926, #867 | Closed: `M/services/backoffice/src/server/composite/document.ts` takes two ids, asks kyc as the operator, fetches nothing else; every `/api` route needs a session (`main.ts:110-125`) |
| Backoffice CMS proxy and translation API reachable with a full-access Strapi token in the bundle | #926: nginx `auth_request` to the BFF | NA: no CMS |
| Reset, password-change and email-verification tokens in clear in player twins | #926: SHA-256 only | Closed: players' tokens are signed and never stored (`ProfileRoutes.scala:302-319`, `realm/Tokens`); merchant's invitation and the programme's tokens are stored by digest (`OperatorsEndpoint.scala:64`, `accounts/Token.scala`) |
| Retired spec 120 email-change routes | #926: deleted | **PORT, S**: players still serves `POST /{playerId}/email-change` and `/email-change/verify` (`Endpoints.scala:56,130`; `ProfileRoutes.emailChange`); the SDK calls neither. Amends spec 008; drop their recordings |
| A3: substrate NetworkPolicy admits every pod | #928 | item 3 above |
| H18: payment sweeps time out silently | not merged | payments area |

Also checked for #854 (`5614a3ba4`) and #709: every `Routes.player` endpoint (12 files) either takes the
player from the token (wallet, exchange, support-agent, game-provider launch) or refuses a path id that is
not the token's (`mine`/`PlayerCaller.matching` in players, kyc, payouts, rg, rewards); second ids are read
inside the player's own record (kyc document, payout destination, game session, message). No player-class
route reads another player's data. Public routes that act (`/internal/realm/*`, Customer.io webhook,
programme `accept-invitation`) verify a secret, a signature or a one-use token first.

## PORT and UNSURE: affiliates

### CPA on the first deposit only (#860, `6a4ebdeaf`), S
- ORIGINAL: `O:substrate/affiliate-service/.../InternalRoutes.scala` (step 4, `ftdGuard`), `AffiliateTwins.ftdPlayerId`;
  spec 107 US3 #4. A player who has deposited before never earns CPA; test "pay no CPA on a later qualifying
  deposit when the first was below the threshold".
- MODULES: the lifetime guard is there (spec 013 change 2), but `players/PlayerAttribution.scala:103-105` makes any
  later `deposit` that meets the minimum a qualifying first deposit while the guard is unset, and FR-013 plus
  `features/programme/commission.feature:28-32` say so on purpose (the original's behaviour at the pin).
- Amends spec 013 FR-013 and that scenario. No wire change; the recording "a first deposit at or above the
  plan's minimum deposit…" still holds. No dependency.

### Password-reset emails (#850 `7a5e46212`, #843 `a28d2e6f4`), S
- ORIGINAL: `AffiliateInviteEmailService.scala` sends `reset_link` for `AffiliatePasswordReset` and
  `AffiliateManagerPasswordReset` (invites keep `invitation_link`) and logs Customer.io's refusal body;
  `AffiliateBrand.forUser` picks the brand the user holds (requested if held, else their first);
  new brandless `POST /v1/affiliates/forgot-password`.
- MODULES: `api/Passwords.scala` `send` fills `invitation_link` and `link`; `api/Managers.scala:95` fills
  `invitation_link` for the manager reset too; `forgot(brand, …)` and the `AffiliatePasswordChanged` send use
  the path's or body's brand unchecked, and `EmailSend.resolve` skips a brand with no message for the kind.
- Amends spec 013 (P5, O16/O17, FR-035). New route and a changed message field: retake or hand-amend the
  password recordings if any assert message data. ankka allows no two endpoints on one prefix, so the
  brandless route needs placing.

### Retired links in the import (#780, `b04507328`), S
- ORIGINAL: `TrackingLinks.scala` (`retired` honoured by listings, clicks, registrations), `scripts/backfill-tracking-links.sh`
  (copies pre-split links into `affiliate-links-<brand>`, retires links owned by the brand slug or `*`).
- MODULES: live behaviour is covered by link revocation (`links/Link.scala`, `Intake` `revoked_link`).
  `tests/original/programme-export/bundle.go:437-453` reads `affiliate-links-<brand>` and never looks at
  `retired`, so once production has run the backfill the retired links import as live links of an
  affiliate that does not exist. Map `retired=true` to `revokedAt` or skip.
- Amends spec 013 FR-039 / spec 019. `import/bundle.json` is retaken at cutover anyway.

### Fees on a GGR correction (#858, `67250dcba`), S, low priority
- ORIGINAL: a correction's admin/provider fee is written only when the round's original fee fact exists.
- MODULES: every `ggr-adjustment` and `ggr-round` delta is charged the brand's fee rates as they stand when
  it is folded (`ledger/ToLedger.scala` `FeeRates(brand.fees…)`, `CommissionAccount.ngr`). Differs only when
  a rate changes between a round's first fact and a late one. Decide the rule (rate of the day corrected)
  before building. Spec 013 FR-014.

### Click id residue (#724 `240ed1e15`, #834 `c5d2240b7`), S
- Carried and percent-encoded already. Missing: the original's shape check (`AffiliateClickId`, dropped not
  refused) at `attribution/api/TrackEndpoint.scala:40` (the value becomes an entity id) and
  `players/api/RegistrationRoutes.scala:167`; and `Registrar.byCode` binds with no click id where the
  original forwards it. The original's wire name is now `affiliateClickId`; MODULES keeps `clickId` (its own SDK).
- Amends spec 012 FR-006/FR-010 (and 008 for the registration field). Depends on the players area.

### UNSURE: `de67efe22` test(fake-st8)
ST8's trailing `free_credit 0.00` after winning free spins is now in the original's stand-in. MODULES'
simulator has no free-spins play scenario (`services/game-provider-simulator/src/main/resources/scenarios/`).
The game-provider area should say whether spec 020 needs one.

## Notable PRESENT

- #856 every win credit counted: `attribution/money/RealMoney.scala` `counted`, `Tally.scala:66-76` (round deltas).
- #767 `intake/Intake.scala:97-101` (`not_a_member`, nothing written).
- #887 `api/OperatorEndpoint.scala:220` (`brand_unknown` before any write).
- #792 `comms/Communications.scala:53-59`, `comms/Notification.scala:34-36`.
- #794 `api/Reports.scala:31-34`, `ledger/CommissionAccount.scala` `ngr`.
- #795 `api/OperatorEndpoint.scala:247-250`, `network/Network.scala`.
- #834 code binding: `attribution/inputs/Registrar.scala:25-37`.
- Specs 250 and 253 (pre-pin, `3d635ad8c`, `47fe8c06b`): deposit parts only, `RealMoney.scala`, spec 025.
  Spec 252 (pre-pin, `80bdef7d0`): NA, a one-off repair; the export reads the correction facts as facts.
- #845: UI, nothing needed (`backoffice/src/web/areas/affiliates/settings.tsx`).

# Research: Drift corrections, money and security

Every finding the spec rests on was read again in this repository's code and in the original at
`origin/main` `3eac7e33a` (2026-12-04), with the instruction to refute it (FR-015). The full
evidence, `file:line` on both sides, is in three files:

- [research/deposits.md](research/deposits.md): FR-001 to FR-004, FR-013, FR-017
- [research/free-rounds.md](research/free-rounds.md): FR-005 to FR-010
- [research/callers.md](research/callers.md): FR-011, FR-012, FR-014

They were written before the decisions of 2026-12-04 below. **Where this file and one of them
disagree, this file holds** (R2, R10, R12 and R18 are where they do). The per-commit analysis the
spec started from is in [drift/](drift/).

## Verdicts

| FR | Finding | Verdict |
|---|---|---|
| 001 | Abandon ends the payment | Real. Refuted in part: it publishes `payment.abandoned`, not `payment.failed`, and engagement sends nothing for it |
| 002 | A capture after a failure or expiry is dropped | Real: at the route, the workflow and the entity |
| 003 | Gigadat's webhook reads the wrong parameter | Real, and worse: `transaction` is never collected from the query |
| 004 | A deposit captured over a limit is refused with no case | Real. The automatic refund specs 004 and 010 promise was never built |
| 005 | A win with no bet in a free-rounds session is paid as real money | Real |
| 006 | `finished` is read as `processing` | Real; rewards would cancel a reward read `finished` after `processing` |
| 007 | A partly played reward waits for its expiry | Real |
| 008 | A reward finalised at expiry whose payment did not start is never paid | Real, on the expiry path only; the round path is repaired by redelivery |
| 009 | The simulator cannot play these shapes | Real |
| 010 | The ticket carries ST8's raw category, which no rate key matches | Real |
| 011 | Service routes admit any service of the project | Real: 24 sites, not 19; a web-hosted process's call arrives as that service |
| 012 | The caller's address is the caller's own statement | Real. The original's rule is itself unsafe on ankka (R12) |
| 013 | Gigadat's webhook is not authenticated | Real |
| 014 | The operators' realm has no lockout | Real; and an existing realm is never changed by the tool |
| 017 | A captured deposit for a player on a break opens no case | Real as a new requirement |
| 018 | The game provider's profile read is refused | Real: `GET …/players/{id}/profile` is an operator route (`players/api/Endpoints.scala:187-189`), so `PlayersClient.profile` answers `Unavailable`; ST8's `player_profile` is answered `error`, `check` answers country `MT`, a launch falls back to `EUR`. `POST …/recently-played` is not served at all |

Dropped from the spec: removing the player's email-change routes (the original's #926). They are
described player routes with scenarios of their own; removing them closes no hole.

## Decisions

### R1. Abandon is an event on the payment, and nothing is published (FR-001)
**Decision**: `Payment.abandon(at)` records `Abandoned(at)` when the payment is open and not yet
abandoned; the cashier's abandon stops calling the workflow. The workflow stays awaiting and its
deadline expires it as today. `OutcomeReporter` reports nothing for `Abandoned`; its mapping of an
old `Failed(player_abandoned)` to `abandoned` stays for journals that hold one.
**Rationale**: the original's "deliberately not an outcome". **Alternatives**: keep a re-meant
`payment.abandoned` fact; rejected, reporting treats it as an end.

### R2. A failed or expired deposit's workflow pauses; it never ends (FR-002)
**Decision** (Trevor, 2026-12-04): `recordFailureStep` and `expireStep` end with a pause, not
`thenEnd`, so a late capture is an ordinary command: `capture` is admitted while open, failed or
expired, and runs `recordCaptureStep` then `creditStep` as any capture. The credit is exactly once
by the wallet's key (the payment id), as today. `Payment.capture` accepts a failed or expired
payment and moves its status, code, reason and time to `superseded*` fields. `fail` and `expire`
still refuse an ended payment, so nothing supersedes a capture.
**Rationale**: no reliance on ankka taking a command after `thenEnd`, which 0.18's source allows
and neither its documentation nor its tests hold. **Alternatives**: re-enter the ended workflow
(research/deposits.md's first choice); rejected by the person.
**Consequences**: every failed or expired deposit keeps a paused workflow. Workflows of deposits
that ended before this change stay ended. A late capture for one of those is not acknowledged
(corrected by the review, 2026-12-05): the route asks the ended workflow, which does not move, so the
gateway is answered `503 OUTCOME_PENDING` and redelivers until it gives up. No brand has taken real
money on these modules, so such deposits exist only on test installations, where this is accepted
rather than keeping a second path for them. The task list sizes the paused workflows against ankka's limits (tasks T002).

### R3. Gigadat's reference is `transaction`, then `transactionId` (FR-003)
**Decision**: the webhook collects both query parameters; `locate` and `locatePayout` read
`transaction`, falling back to `transactionId`. The `cookie` field stops being read as a token, as
the original.

### R4. Gigadat's source addresses are an installation setting (FR-013)
**Decision**: `GIGADAT_WEBHOOK_SOURCE_IPS` (a CIDR list, IPv4 and IPv6) in psp-gateway's settings,
from `setting:GIGADAT_WEBHOOK_SOURCE_IPS` in `shared/payments/manifest.json` and both overlays'
`settings.env`. Non-empty: a sender whose address (R12's helper, last forwarded entry) is outside
it is answered `403 forbidden`; an unreadable address is outside. Empty: check off, one warning at
start. Malformed: the service does not start.
**Readiness**: the modules tool refuses a real-money brand when `GIGADAT_BASE_URL` is set and the
list is empty or malformed, naming "the payment provider's source addresses". "Enabled" is the
base URL, because the tool cannot see terminals and no Gigadat terminal works without it.
**Not settled by reading**: whether the GKE edge's last forwarded entry is the sender (R12).
**Known gap**: the vendor's agent does not run the check; a real-money brand is applied with the
tool until it does (spec FR-013).

### R5. The brand's choice lives in responsible gambling's settings; the wallet decides (FR-004)
**Decision**: `BrandSettings.capturedOverLimit` (`credit` default, or `refuse`), changed through
the existing `PUT …/rg/settings` under `config.brand`, audited by the existing settings audit.
`/may-deposit`'s `over_limit` answer carries `captured`. The wallet's deposit flow: allowed credits;
over limit with `credit` records the breach, credits, then opens the case; over limit with
`refuse` answers `OVER_LIMIT` as today, then opens the case. `open-case` is a durable step retried
with backoff; the deposit's outcome is in the flow's state before it, so merchant's poll does not
wait for the case. A credited deposit counts toward the limit as any deposit does.
**The case**: `POST …/rg/deposit-cases`, admitting the wallet alone. Its id is derived from the
payment id, so a repeat opens nothing. Type `deposit_limit`, trigger `system`, status open.
**The payment's read**: the status stays the provider's (`COMPLETED`); the read gains
`credit: "refused"` and its reason, and the SDK shows "not credited". A new status would touch
every reader of the status.
**The promised automatic refund** (spec 004 FR-021, spec 010 FR-013) was never built and is not
built here; both texts are amended to "a case, for an operator to refund at the provider".

### R6. A captured deposit for a player on a break or self-excluded: refused, one case (FR-017)
**Decision**: the same flow and route as R5 with reason `cooling_off` or `excluded`. The case's
type is a new one, `deposit_refused`: `cool_off` and `self_exclusion` carry an end, engagement
suppresses on them and reporting counts them. Amends spec 010 FR-026's case vocabulary, the
backoffice's case types and the glossary (`deposit refused case`).

### R7. A credit with no debit takes the session's grant (FR-005)
**Decision**: game-provider only. `Callbacks.credit` passes the ticket's grant in the job;
`Settlement.creditOnly` names the grant when the amount is above zero, the round is untagged and
holds no debit answered `ok`; `MoneyMoves.credit` then tags the round as `debit` does and makes no
wallet call. Rewards learns through the existing `round_settled.freeRoundsGrant`. "No debit" is "no
debit recorded for the round", so a second win on a real-money round stays a provider credit.

### R8. `finished` is a status in both services, shipped together (FR-006)
**Decision**: `BonusStatus.Finished` in game-provider (`St8Adapter.bonusStatus`) and in rewards
(playable; `FreeRounds.pollStep` treats it as confirmed). Rewards is applied before game-provider
in a brand, or in the same apply: an old rewards reading `finished` would poll to its limit and
cancel the reward.

### R9. A recurring timer per partly played reward asks the provider (FR-007)
**Decision**: `Clock.Provider`, a recurring ankka timer `provider-<reward>` every two minutes, set
when a round is counted with rounds remaining and cancelled at finalisation and every ending. Its
handler asks game-provider within the service's 2 s request bound, never retries inside the
handler, and always answers done. The first `finished` is recorded with the existing
`ProviderStatusRecorded` (its `at` is "since"); at or after since + five minutes the reward is
finalised by the same private `finalisation` the expiry uses and its payment started. Partly played
is `1 <= played < count`; a batch reported as one round counts 1 of N and starts the timer. A
reward nothing was played on has no timer and expires unused. No new stored event.
**Bound**: ankka's timer sweeper takes 100 due timers a poll and waits for the batch; N rewards
need N/120 runs a second.

### R10. A payment clock repairs an interrupted finalisation (FR-008)
**Decision**: `Clock.Payment`, set from `FreeRoundsFinalised` with an amount above zero, due at
once, retried by ankka until `WalletSteps.pay` returns. The endings cancel every clock except it.
The single claim stays `WalletStep.start` under `<reward>/<step>`; the direct calls stay as the
fast path and whichever runs second is a no-op. No start-up code.

### R11. The simulator plays the provider's free-round shapes (FR-009)
**Decision**: `/test/free-spin` sends the win as `free_credit` and, after a win, a trailing
`free_credit` of zero (on by default); `batch` spends the whole instance as one round; `noDebit`
sends the credit alone on a new round. A spent instance is `finished`, not `used`; instances in the
operator envelope are `{player, status}`. `tests/port/simulator/OperatorApi_BonusLifecycle.json`
and the free-spin instruction recordings are retaken in this build from the original's standalone
`tests/fake-st8` (a Go program; no cluster). `batch` and `noDebit` are not in `fake-st8`: they are
new to spec 020, shaped from the original's adapter code and ST8's documented callbacks, and named
as such there. The house provider needs no code change.

### R12. The caller's address is the last forwarded entry; one implementation (FR-012)
**Decision**: `contract.http.CallerAddress.resolve(caller, ownProject, header, trustTestHeader)`:

| Caller | Address |
|---|---|
| any, on an installation marked for tests | `x-test-ip` when present, else as below |
| the brand's own `player-site`, or a local caller | `x-real-ip`, else the last `x-forwarded-for` entry |
| the gateway, a machine, any other service | the last `x-forwarded-for` entry only |

Used by players (four sites), ingest and attribution; a click's body `ip` and `country` are
believed only from a forwarder or a local caller. ankka's edge (Envoy Gateway) appends the peer it
accepted the connection from and sets no header of its own, so the original's preference for
`X-Real-IP` would let a caller set it.
**Marked for tests**: `TRUST_TEST_ADDRESS=true` (now `TEST_INSTALLATION=true`; amended by spec 029, 2026-12-06, FR-019) in an overlay's `settings.env` (dev-kind only),
derived by the tool to `casino-trust-test-address`, bound to `CASINO_TRUST_TEST_IP_HEADER` on
`players`. Two locks: the tool refuses a real-money brand on such an installation, and `players`
refuses to start with both set.
**The deposit's customer address**: today `players` starts the deposit and sends no address, so the
provider is sent the cluster's. The SDK's start-deposit row forwards the visitor, and `players`
adds `customerIp` from `CallerAddress.resolve` of that request.
**Not settled by reading**: what the last entry is on GKE behind Google's load balancer. One
request through the edge, read before any source address is configured or a real-money brand is
applied (quickstart §5). If a second hop is there, the fix is a trusted-hop count in ankka's edge.

### R13. Callers are named at the route (FR-011)
**Decision**: in `contract.access.Routes`, `service()` and `projectOrPaymentsOperator` are
deleted; `serviceOf` refuses a name that is no module's service; `granted(route, inProject*)`
replaces `service(Some(route))`; `serviceNamed` takes the names it admits. The 24 sites take the
callers in research/callers.md's table: wallet's money routes name game-provider, rewards, payouts,
exchange, support-agent and players route by route; `players`' roles read names the eleven
services that poll it and the backoffice; six status routes drop the service branch (the backoffice
sends the operator's token); routes nothing calls are `Acl.DenyAll`, with the spec that will give
them a caller named beside them; the house provider's `/v1/games` names its games from
`PROVIDER_GAMES` in `shared/games/manifest.json`, empty until a game is deployed.
**The backoffice is named on three `players` reads** (roles, modules, brand configuration): it
reads them by identity, one in a background loop with no operator present. The player site is
named nowhere.
**The check**: a source scan in the contract's tests fails on `Callers.anyInProject`,
`Callers.anyService`, `Routes.service(` or an ACL pattern `Caller.Service(_, _)`-by-project under
`services/*/src/main`; the compiler does the rest once `Routes.service` is gone.
**Rollout**: only callees change and each names its present callers, so no order of applying
breaks a brand; the contract publishes first.

### R14. The realm's settings are converged (FR-014)
**Decision**: the eleven keys in `eitheror-operators.json`; `eventsExpiration` in
`casino-template.json`. `Realm.protect` reads a realm's settings and sends the keys that differ in
one update; `Realm.ensure` calls it for `eitheror` and each `casino-<slug>`, so `ankka casino realm`
and `apply` bring an existing realm to them and a second run changes nothing. A partial realm
`PUT` is probed once on the dev installation; the fallback is read, merge, `PUT` whole.

### R15. The kind of game is mapped at launch (FR-010)
**Decision** (identity rule: Trevor, 2026-12-04): `gp/catalogue/ContributionKind.of(category)`:
the original's table (21 of ST8's categories to slots, table, live dealer, poker, sports; six to
none), then a category that is itself one of the six kinds maps to itself, else none. The ticket's
`gameCategory` is the kind; the game session opened at `players` and the round's `gameType` keep
the catalogue's own category for display and reporting. The wallet and the backoffice do not
change. An open session keeps the ticket it has until it ends. `bingo` has a rate and no category.
The table is in research/free-rounds.md.

### R16. `players` serves the game provider its two reads (FR-018)
**Decision**: on `players`' service endpoint, `serviceOf("game-provider")`:
`GET …/players/{playerId}/game-profile` answering `{defaultCurrency, country, dateOfBirth,
registeredAt}`, 404 for an unknown player; `POST …/players/{playerId}/recently-played` with
`{gameId}`, 204. game-provider's `NeighbourPaths.profile` moves to the new path (the operator's
`…/profile` keeps its permission). `dailyDepositLimit`, which spec 003's `neighbours.md` lists as
optional, is not served: it is responsible gambling's. The original's adapter *does* band ST8's
`bet_limits` from it; see *Found during implementation*, F1.
**Rationale**: a path of its own keeps the operator route's ACL single-purpose (ankka: no two
endpoints share a prefix; routes of one endpoint set their audience with `withAcl`).

### R17. Where each scenario is bound
In plan.md.

### R18. The readiness scenario lives with the manifest's (FR-013)
**Decision**: "an installation that enables an unsigned payment provider with no source addresses"
is a row of `features/brands/manifest.feature`'s real-money outline, bound in the modules tool's
`ManifestFeatures`, beside the new "an installation marked for tests is refused a brand marked for
real money".

## Checks the build makes before relying on a decision

- T002: the number of paused deposit workflows a brand accumulates, against what ankka documents
  for paused workflows; if there is a cost, an expiry of the pause after a period (the original's
  providers do not capture after days) is added and named.
- T003: a partial `PUT /admin/realms/{realm}` on the dev installation's Keycloak.
- quickstart §5: the GKE edge's forwarded entries (needs the installation; Trevor).

### Answered during the build (2026-12-04)

- **T002, paused workflows.** ankka's `build/workflows.md`, *Pausing for something outside*: a
  `thenPause()` with no deadline waits for a command and holds nothing but the workflow's journal,
  which the deposit already has; an idle workflow is removed from memory and brought back by the
  next command. Only a pause *with* a deadline keeps a timer row (`ankka-pause-<component>-<id>`).
  So `recordFailureStep` and `expireStep` end with `thenPause()` and no deadline: nothing grows with
  the number of failed or expired deposits beyond their journals, and no expiry of the pause is added.
- **T003, a partial realm update.** Against Keycloak 26.0.7 (`start-dev`, a throwaway container): a
  realm created with `displayName`, `registrationAllowed` and `accessTokenLifespan: 777`, then
  `PUT /admin/realms/probe` with only `{"bruteForceProtected": true, "eventsExpiration": 7776000}`,
  answered 204 and read back with every other setting unchanged. `RealmAdmin.updateRealm` sends only
  the keys that differ.

## Found during implementation

### F1. ST8's bet-limits band comes from responsible gambling's `may-play` (2026-12-05, Trevor)
R16 was wrong about the original: its ST8 adapter answers `player_profile` with `bet_limits` banded
from the player's daily deposit limit (at most 50 major units `low`, at most 200 `medium`, above
`high`, `medium` with none; `St8Routes.scala:863` at 3eac7e33a); its launch body sends `medium`
always (`SessionRoutes.scala:725`).
**Decision**: responsible gambling's `GET /{player}/may-play` (game-provider alone already) answers,
in its 200 and its 403, `dailyDepositLimits`: the player's in-force `DEPOSIT_DAILY` limits, minor
units by currency. game-provider bands the launch currency's limit at launch, from the call it
already makes, and asks `may-play` once on `player_profile`, banding `medium` when it fails.
**Rationale**: the band is advisory (ST8's stake range); the limits are enforced by `may-bet` on
every debit, synchronously. Riding on `may-play` adds no route, no caller and no call at launch.
The launch stays a synchronous sequence, not a workflow: before the ticket every step is a read
that fails closed, no money moves, and the player retries a failed launch.

### F2. The list of recordings to retake lives in `tests/port/README.md` (2026-12-05)
T059 asked for it in `tests/original/README.md`, but spec 030's FR-044 test holds `tests/original/`
unchanged on any branch. The list is under *To retake at 3eac7e33a* in `tests/port/README.md`, beside
the recordings it names, and each recording's parity test names it as a divergence until it is retaken.

## Follow-ups this spec leaves

- Retaking the original's recordings the wire changes touch (abandon, the payment read, Gigadat's
  webhook) at the new pin: needs the original run locally.
- An issue on ankka: document and test whether a workflow takes a command after `thenEnd`.
- An issue on ankka-vendor: module-declared readiness conditions (R4).
- `players`' export fan-out asks wallet and merchant for a route neither serves;
  `merchant` and `psp-gateway` admit `players`/`payouts` by name in any project;
  `backoffice`'s worklist asks a path its table does not hold (research/callers.md, "Found on the
  way"). Each is recorded for the drift spec of its area.
- The launch (F1): the game session `players` opens is best effort, so a failed open leaves a session
  id `players` never saw; retry it from the ticket's session rather than inventing one. The three
  launch checks (`players`, kyc, responsible gambling) are independent reads and could run at once.

## Design finished

2026-12-04: analyze reported nothing above LOW.

# Callers: every site that admitted by project, and whom it names now

FR-011, research R13. `B` = `/v1/casino/brands/{brand}`. "bearer" = the backoffice server calls the
route with the operator's token, so the operator branch admits it and no service is named. The
callers were found from each caller's client code, not from specs. This table is what the build
changes and what each callee's kit proves (one case per row and caller).

Decisions applied to the table: a route nothing calls is `Acl.DenyAll`, with the spec that will
give it a caller named beside it (D6); the six status routes drop the service branch (D7); the
house provider's `/v1/games` names its games from `PROVIDER_GAMES` (D5); `merchant`'s `/status`
takes the payments-operator ACL, as `psp-gateway`'s does.

| # | File:line | ACL today | Route(s) covered | Services that call it today (caller file) | New ACL |
|---|---|---|---|---|---|
| 1 | `attribution/.../api/AttributionEndpoint.scala:32` | `service()` | `POST B/attribution/players/{player}/erasure` | **nobody** (not in `ErasureWorkflow.own`, `players/.../erasure/ErasureWorkflow.scala:205-211`; its path is not the `…/erasure/players/{player}` shape `Render.erasureTargets` wires) | `playersOnly` |
| 2 | `engagement/.../api/SendEndpoint.scala:24` | `service()` (endpoint default) | `POST B/engagement/sends` | `players` (`players/.../clients/Neighbours.scala:64`) | `playersOnly` (what `contract/access/routes.md:36` already says it is) |
| 3 | `exchange/.../api/ServiceEndpoint.scala:29` | `service()` (endpoint default) | no route: both routes are in `withAcl` blocks (`:33` markets, `:60` players) | n/a | `Acl.DenyAll` |
| 4 | `game-provider/.../api/Endpoints.scala:100` | `service()` | per provider: `POST B/game-provider/<p>/players/{playerId}/known`, `POST …/bonuses`, `GET …/bonuses/{grantId}`, `POST …/bonuses/{grantId}/cancel`, `GET …/spin-values` | `rewards` (`rewards/.../clients/GameProvider.scala:64-79`) | `serviceOf("rewards")` |
| 5 | `kyc/.../api/ServiceEndpoint.scala:19` | `service()` (endpoint default) | no route (all four blocks set their own) | n/a | `Acl.DenyAll` |
| 6 | `kyc/.../api/ServiceEndpoint.scala:22` | `anyOf(operatorMay(identity.review), service())` | `GET B/kyc/status` | `backoffice`, bearer (`backoffice/src/server/routes.ts:181`, `composite/freshness.ts:69-71`) | `operatorMay` alone |
| 7 | `payouts/.../api/ServiceEndpoint.scala:22` | `anyOf(may(withdrawal.read), service())` | `GET B/payouts/status` | `backoffice`, bearer (`routes.ts:467`) | `may(...)` alone |
| 8 | `players/.../api/Endpoints.scala:387` | `service()` (endpoint default) | `GET B/players/roles` | `wallet`, `game-provider`, `rewards`, `kyc`, `responsible-gambling`, `payouts`, `engagement`, `support-agent`, `public-api`, `reporting`, `attribution` (each service's `api/BrandRoles.scala`, polled every 10 s by `contract/.../access/RoleBags.scala:85`), and **`backoffice` with no bearer** (`backoffice/src/server/roles.ts:112,117`) | `serviceOf(` those twelve `)` |
|   |   |   | `GET B/players/config/{name}` | `rewards` (`rewards/.../clients/Players.scala:20`, `brand-config`), **`backoffice` with no bearer** (`roles.ts:119`, `brand-config`) | `serviceOf("rewards", "backoffice")` |
|   |   |   | `GET B/players/modules` | **`backoffice` with no bearer** (`roles.ts:118`) | `serviceOf("backoffice")` |
| 9 | `players/.../api/Endpoints.scala:419` | `anyOf(operatorMay(player.read), service())` | `GET B/players/status` | `backoffice`, bearer (`routes.ts:465`) | `operatorMay` alone |
| 10 | `provider/.../edge/games/GamesEndpoint.scala:28` | `serviceNamed("games")` | all of `/v1/games`: `PUT`/`DELETE /registry/{code}`, `POST /sessions/{token}/check`, `GET /sessions/{token}`, `POST …/rounds/{roundId}/stake\|settle\|cancel`, `GET /callbacks/{id}` | game services of project `games`. **None is in this repository** (`shared/games/manifest.json` lists only `provider`); a game's name is data (the `owner` a registration records) | see Decision D5 |
| 11 | `responsible-gambling/.../api/Endpoints.scala:217` | `service()` (endpoint default) | no route | n/a | `Acl.DenyAll` |
| 12 | `responsible-gambling/.../api/Endpoints.scala:220` | `anyOf(operatorMay(protection.read), service())` | `GET B/rg/status` | `backoffice`, bearer (`routes.ts:203`) | `operatorMay` alone |
| 13 | `rewards/.../api/RewardsEndpoint.scala:31` | `anyOf(operatorMay(reward.read), service())` | `GET B/rewards/status` | `backoffice`, bearer (`routes.ts:468`) | `operatorMay` alone |
| 14 | `support-agent/.../api/ServiceEndpoint.scala:10` | `service()` | `GET /v1/casino/agent-service/{brand}/health` | **nobody** | see D6 (`Acl.DenyAll`, or delete the route) |
| 15 | `wallet/.../WalletService.scala:63` and the default at `api/ServiceEndpoint.scala:47` | `anyOf(operatorMay(wallet.read), service())` | `GET B/wallet/status` | `backoffice`, bearer (`routes.ts:466`) | `operatorMay` alone; the constructor default becomes `Acl.DenyAll` |
| 16 | `wallet/.../api/ServiceEndpoint.scala:51` | `service()` (endpoint default) | `POST B/wallets/{p}/{c}/bets`, `/wins`, `/rollbacks`, `/losses` | `game-provider` (`game-provider/.../clients/WalletClient.scala:83-95`) | `serviceOf("game-provider")` |
|   |   |   | `POST …/provider-credits` | `game-provider` (`WalletClient.scala:100`), `rewards` (`rewards/.../clients/Wallet.scala:142`) | `serviceOf("game-provider", "rewards")` |
|   |   |   | `POST …/awards`, `/awards/forfeit`, `/awards/cancel`, `/awards/close-pending-cap`, `/awards/switch`; `GET …/restricted-funds` | `rewards` (`clients/Wallet.scala:114-145`) | `serviceOf("rewards")` |
|   |   |   | `POST …/holds`, `/holds/release`, `/holds/confirm`, `/holds/reverse` | `payouts` (`payouts/.../clients/Wallet.scala:51-65`) | `serviceOf("payouts")` |
|   |   |   | `GET …/holds/preview` | `payouts` (`clients/Wallet.scala:42`), `support-agent` (`support/.../clients/Clients.scala:63`) | `serviceOf("payouts", "support-agent")` |
|   |   |   | `GET …/balance` | `game-provider` (`WalletClient.scala:106`), `support-agent` (`Clients.scala:61`) | `serviceOf("game-provider", "support-agent")` |
|   |   |   | `GET …/transactions` | `support-agent` (`Clients.scala:62`) | `serviceOf("support-agent")` |
|   |   |   | `GET …/deposit-sums` | `players` (`players/.../clients/Neighbours.scala:86`) | `playersOnly` |
|   |   |   | `POST …/reservations`, `/reservations/release`, `POST B/settlements` | `exchange` (`exchange/.../ports/WalletClient.scala:32-40`) | `serviceOf("exchange")` |
|   |   |   | `PUT B/wallet-config/bet-switches`, `POST …/adjustments`, `GET …/lifetime-totals`, `GET …/sums` | **nobody** (the backoffice's adjustments and lifetime totals go to the operator prefix, `routes.ts:151,156`) | `Acl.DenyAll` (D6) |
| 17 | `wallet/.../api/ServiceEndpoint.scala:320` | `serviceNamed(ownProject)` | `POST B/accounts/{kind}/{name}/splits`, `/merges`, `/payments` | `exchange` (`ports/WalletClient.scala:43-52`) | `serviceNamed(ownProject, Set("exchange"))` |
|   |   |   | `GET B/accounts/{kind}/{name}/balance` | **nobody** | same block, `exchange` (spec 022 FR-012 gives it to the owner) |
| 18 | `wallet/.../api/ServiceEndpoint.scala:354` | `serviceNamed(ownProject, granted moves)` | `POST B/accounts/{kind}/{name}/moves` | **nobody**; no manifest grants it (`modules/predictions/module.json` grants topics only; the pool's clearing is spec 024, unbuilt) | `serviceNamed(ownProject, Set("exchange"), granted moves)` (spec 022 FR-013) |
| 19 | `wallet/.../api/ServiceEndpoint.scala:367` | `serviceNamed(ownProject, granted credit-line)` | `PUT B/accounts/{kind}/{name}/credit-line` | **nobody**, as 18 | as 18 |
| 20 | `wallet/.../api/ServiceEndpoint.scala:400` | `service(Some(granted deposits))` | `POST B/wallets/{p}/{c}/deposits` | `merchant` of project `payments`, by grant (`merchant/.../wallet/WalletClient.scala:61`; `modules/core/module.json` grants.made). No service of the brand's project | `Routes.granted(route)`: grantees only, no in-project name |
| 21 | `wallet/.../api/ServiceEndpoint.scala:415` | `service(Some(granted outcome))` | `POST B/payments/{paymentId}/outcome` | `merchant` of `payments`, by grant (`WalletClient.scala:66`) | as 20 |
| 22 | `merchant/.../api/Endpoints.scala:157` | `Acl.allowCallers(Callers.anyInProject)` | `GET /status/` | **nobody** in code (the comment says "for the project and its gauge") | `Acl.DenyAll`, or the payments-operator ACL: D6 |
| 23 | `psp-gateway/.../api/OutcomesEndpoint.scala:52` | `projectOrPaymentsOperator(project)` | `GET /status/` | no service; a payments operator through the ingress | `paymentsOperator` alone; `projectOrPaymentsOperator` is deleted from `Routes` |

(Sites 15 and 16 count as three code sites, 8 as one: 24 in all.)

## Named on purpose

- `backoffice` on three `players` reads (`/roles`, `/modules`, `/config/brand-config`): it reads
  them by its identity, the first in a background loop with no operator present.
- `player-site` nowhere.

## Not changed by FR-011

Routes that already name their callers (`serviceOf`, `playersOnly`, `Identities.*`): 40 sites.
Routes that admit `players` or `payouts` by name in any project (`merchant` `ErasureEndpoint`,
`OperatorsEndpoint`, `psp-gateway` `PspEndpoint`): by name, not by project; recorded as a follow-up.

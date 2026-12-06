# Plan research: callers (FR-011, FR-012, FR-014)

M = `~/Documents/projects/eitheror/ankka-modules` (branch `034-drift-corrections`, working tree).
O = `~/Documents/projects/eitheror/eitheror-platform` at `origin/main`.
A = `~/Documents/projects/thinkmorestupidless/ankka` at tag `v0.18.0` (what M pins).
Nothing was built or run. Every claim below is from reading code and ankka's docs; where a claim is
about a running system (Envoy's behaviour, Keycloak's partial `PUT`) it is marked *not verified here*.

Caller inventories for the Scala services and the two TypeScript servers were gathered by three
read-only search agents and spot-checked by me against the files; rows I checked myself are the
callee route lists, the ACLs, and every "nobody calls" claim that drives a decision.

---

## FR-011: every service-class route names the services it admits

### 1. Verdict: REAL

`Callers.anyInProject` admits any workload whose certificate names the service's own project, and a
web-hosted service's process is such a workload.

- ankka: `A:modules/http/src/main/scala/com/thinkmorestupidless/ankka/http/Caller.scala:143`
  `case (AnyInProject, Caller.Service(cp, _)) => cp == self.project`; `:137` `case (_, Caller.Local) => true`
  (every caller-naming matcher admits a local caller).
- A web-hosted process's call is seen as that service: ankka docs `reference/web-hosting.md`,
  "Calling another service": *"The service is told the caller `Service(<this project>, <this service>)`"*.
  `deploy/web-hosting.md` says the same. Neither `backoffice` nor `player-site` declares mounts
  (`M/modules/backoffice/module.json`, `M/modules/player-site/module.json`), so every call they make
  is the process's and arrives as `Service(<brand>, backoffice|player-site)`.
- M: `M/contract/src/main/scala/io/eitheror/casino/contract/access/Routes.scala:322`
  (`Callers.anyInProject +: granted`), `:346-360` (`serviceNamed`: `case Caller.Service(`project`, name) => Allow`).
- So today `backoffice` and `player-site` are admitted, with no sign-in, to every route in the table
  below, wallet's bets, wins, awards, holds and adjustments included
  (`M/services/wallet/src/main/scala/io/eitheror/casino/wallet/api/ServiceEndpoint.scala:51`).
- O: the equivalent is #928 (`3eac7e33a`), a NetworkPolicy naming the twin API's callers. Not a code
  port; the rule (named callers) is.

**The count, reconciled.** `grep 'Routes.service('` over `services/*/src/main` gives 19 lines: 16 bare
`Routes.service()` code sites, 2 granted `Routes.service(Some(...))` sites (wallet `:400`, `:415`) and
one comment (wallet `ServiceEndpoint.scala:27`). The drift file's 17 is the 16 bare sites plus that
comment. Neither counts the 4 `Routes.serviceNamed(` sites, nor two sites that admit by project
without going through `Routes.service`: `merchant` `Endpoints.scala:157`
(`Acl.allowCallers(Callers.anyInProject)` written directly) and `psp-gateway`
`OutcomesEndpoint.scala:52` (`Routes.projectOrPaymentsOperator`, whose service branch is
`Caller.Service(project, _)`). **24 production sites admit by project alone.**

### 2. THE TABLE

Paths: `B` = `/v1/casino/brands/{brand}`. "bearer" = the backoffice server calls it with the
operator's token (`M/services/backoffice/src/server/proxy.ts:47`), so the operator branch of an
`Acl.anyOf` admits it and the service branch is not needed.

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

**Flags.**

- **A web-hosted process calling with no sign-in today (would break if not named):** `backoffice`
  reads `GET B/players/roles`, `/players/modules` and `/players/config/brand-config` by its identity
  alone (`roles.ts:112-119`), the first from the event stream's background loop. They are named in
  row 8. Its other no-bearer calls go to `backoffice-state`, already `serviceOf("backoffice")`
  (`backoffice-state/.../SessionEndpoint.scala:15`, `PreferencesEndpoint.scala:14,47`).
  `player-site` makes **no** call to a non-public route without the player's bearer or the cashier
  ticket (every row of `sdk/player/src/{core,casino,engagement,support}/routes.ts` is `public`,
  `player` or `ticket`; `sdk/player/src/server/passThrough.ts:55-66`). So `player-site` is named
  nowhere, and neither web-hosted service is named on any wallet route: the spec's scenario holds.
- **Routes nothing calls:** rows 1, 14, 22; wallet's `bet-switches`, service `adjustments`,
  `lifetime-totals`, `sums`, account `balance`, `moves`, `credit-line`.
- **Callers in another project (must be a grant):** rows 20, 21 (`payments/merchant`, granted in
  `modules/core/module.json`). Already correct elsewhere and untouched: `payouts`
  `OutcomeEndpoint.scala:33` (grantees only), `psp-gateway` `Identities.payouts`.
- **Found on the way, not FR-011's (each needs its own look):**
  - `game-provider` calls two `players` routes that `players`' service endpoint does not serve:
    `GET B/players/{p}/profile` and `POST B/players/{p}/recently-played`
    (`game-provider/.../clients/Neighbours.scala:15-16,60-63`; `players/.../api/Endpoints.scala:387-424`
    has neither; the only `recently-played` is the player's `GET`, `:94`). They answer 404 today,
    whatever the ACL. If they are added, name `game-provider`.
  - `players`' export fan-out asks `wallet` and `merchant` for `GET …/exports/players/{player}`,
    which neither serves (`wallet` has only the erasure `POST`, `ServiceEndpoint.scala:389`).
  - `merchant` `ErasureEndpoint.scala:21`, `OperatorsEndpoint.scala:234` and `psp-gateway`
    `PspEndpoint.scala:17` admit `Caller.Service(_, "players"|"payouts")`: a name in **any** project.
    That is by name, not by project, so FR-011 does not reach it, and the handlers scope by the
    caller's project. A non-brand project with a service called `players` would be admitted.
  - `backoffice/src/server/composite/worklist.ts:177` asks a path the table does not hold, so that
    worklist kind is never fetched.

### 3. Decision

**D1. `Routes.service()` with no names goes.** In `contract.access.Routes`:

- delete `service(grantedRoute: Option[GrantTarget.Route] = None)`;
- keep `serviceOf(name, more*)` and `playersOnly`; `serviceOf` gains a `require` that each name is a
  service of a module (`Layout.Modules.flatMap(_.services)`), so a misspelt or retired name fails
  the service's start and every one of its kits, not a call in production. `Layout` reads the
  packaged `modules/*/module.json` (`Layout.scala` `ModuleResources.read`), so the names an ACL may
  use **are** the manifests' service names: the ACL and the manifest cannot disagree on what exists;
- `granted(route: GrantTarget.Route, inProject: String*)`: the route's grantees from
  `Layout.BrandGrantsMade`, plus any in-project names given (none today). Replaces
  `service(Some(route))`. The existing `granted(service: String): Vector[(Route, Acl)]` (used only by
  `AccessFeatures`) is rebuilt on it;
- `serviceNamed(project, names: Set[String], grantedRoute: Option[...] = None)` (and the three-argument
  test overload with the grants given): admits `Caller.Service(project, n)` only when `names(n)`,
  a grantee when granted, and `Caller.Local`; the principal stays `service:<project>/<name>`. `names`
  must be non-empty unless a route is granted. This is what replaces the project-wide admission for
  wallet's non-player accounts: spec 022 FR-006's owner is still the certificate's name, and the
  only service that may become an owner in the brand's project is `exchange` (spec 022 FR-013);
- delete `projectOrPaymentsOperator`.

**D2. The per-route lists live at the route, in the ACL**, as the 40 sites that already use
`serviceOf` have them. No second table to keep in step. `contract/access/routes.md` keeps its 22
`service` rows and each gains its callers in a new `Callers` column (the file is already where a
grant's target must be listed; `ReadOnlyRoutesSuite` reads only the first four columns, so a fifth
is safe). It stays "the rows the contract is held to", not every route.

**D3. The build-time check** grows in `contract`'s tests, which run in the root build
(`just test`) and already bind `features/brands/access.feature`
(`contract/src/test/scala/io/eitheror/casino/contract/steps/AccessFeatures.scala`):

- a new `contract/src/test/scala/io/eitheror/casino/contract/access/ServiceRouteScan.scala` walks
  `services/*/src/main/**/*.scala` from the repository root (as `GherkinSuite` and
  `tools/modules`' `ReadOnlyRoutesSuite` already read repository files) and fails on any of:
  `Callers.anyInProject`, `Callers.anyService`, `CallerMatcher.AnyInProject`, `Routes.service(`,
  and a `Caller.Service(` pattern whose name position is `_` inside an `Acl.` expression. The
  compiler does the rest: with `Routes.service` and `projectOrPaymentsOperator` deleted, a service
  that still calls them does not build;
- `RoutesSuite` gains the unit cases for `serviceOf` (unknown name refused), `granted` and
  `serviceNamed` with names.

`tools/modules` does not grow: its checks are about manifests and `routes.md`, and the names are
already tied to the manifests through `Layout`.

**D4. Local callers.** Unchanged and needing nothing: `Acl.allowCallers` admits `Caller.Local`
whatever it names (`A:…/Caller.scala:137`), and `serviceNamed` keeps its `Caller.Local` branch. The
kits name a caller with `LocalCallers.header(Caller.Service(...))` under plain HTTP only (`A:…/Caller.scala`
`LocalCallers`: "under TLS the header is not read at all"). The simulator and the house provider
reach a brand through the gateway on public, signed routes (`provider-core/.../brands/Sender.scala:52`),
so no service-class route is involved. Under `ankka local up` services hold certificates and are
`Service(project, name)` like anywhere else: they are admitted because they are named.

**D5. The house provider's `/v1/games` (row 10).** The caller's name is the game's identity and the
handlers already refuse a caller that does not own the code (`GamesEndpoint.scala:31`). The games
that may register are an installation's fact, not code. Decision: `serviceNamed("games", names)`
with `names` read from a new variable `PROVIDER_GAMES` (comma-separated service names), set in
`shared/games/manifest.json`; empty admits no service (local callers still). This needs Trevor: see
Risks.

**D6. Routes nothing calls** get `Acl.DenyAll` (the ACL kept beside the route, with a comment naming
the spec that will give it a caller), not deletion: deleting a route is a wire change and each
belongs to another spec's text (spec 002's `bet-switches`, `sums`, `lifetime-totals`; spec 017's
health; spec 004's `/status`). `merchant`'s `/status` gets `paymentsOperator` like `psp-gateway`'s
if Trevor wants it readable; otherwise `DenyAll`.

**D7. Status routes** (rows 6, 7, 9, 12, 13, 15): the service branch is dropped. The backoffice
already sends the operator's token to every one (`proxy.ts:47`, `freshness.ts:71`).

### 4. Rationale and alternatives

- *Rationale:* the pattern already exists at 40 sites; the change is to finish it and take away the
  recipe that let a route skip it. Names at the route are read with the handler and reviewed with it.
- *A central caller table in `contract` keyed by (service, method, path)* : rejected. Every route
  would be declared twice, and a service's ACL would need a new contract release to gain a caller.
- *Callers listed in the module manifest and rendered into the environment*: rejected. An ACL read
  from deploy-time data can be changed without review, and the vendor's manifest format has no
  field for it.
- *`Callers.granted` (ankka 040) for in-project callers*: rejected. Grants are for other projects
  and machines; `Layout`'s comment already plans `Callers.granted` for the cross-project list only.
- *Keep the service branch on `/status` and name `backoffice`*: rejected; it would put a
  web-hosted service on six more routes for nothing.

### 5. Stored data and wire

None stored. No route, request or response field changes. Refusals that change: a brand service
not named on a route now gets `403` (ankka's "not permitted by this endpoint's acl") where it got
the route's answer; nothing calls those today. New config key: `PROVIDER_GAMES` on `provider`
(`shared/games/manifest.json`), if D5 stands. `contract/access/routes.md` gains a column.
The contract's version moves (`casino-contract`): `Routes.service` and `projectOrPaymentsOperator`
are removed, so every service rebuilds against it (see Rollout).

### 6. Tests

| Scenario (`features/brands/access.feature`) | Bound at | Level | Fails today? |
|---|---|---|---|
| one part of a brand is refused by a part that does not name it | `contract/.../steps/AccessFeatures.scala`: `decide(Routes.serviceOf("game-provider"), Request(caller = Service(brand, "kyc")), at(brand))` | contract unit (`Requests.decide`) | passes today for `serviceOf`; it pins the recipe |
| a part of a brand that faces the internet is refused the wallet's service routes with no sign-in (player site, backoffice) | `services/wallet/src/test/.../features/RouteFeatures.scala` over the wallet's kit, every route of `ServiceEndpoint` called as `Service(brand, "player-site")` and `Service(brand, "backoffice")` with no token; `AccessFeatures.ranElsewhere` points at it | wallet bound features (in-process kit) | **FAILS today** (admitted); this is FR-016's test for FR-011 |
| no service route admits a caller for being part of the brand alone | `AccessFeatures` step calling `ServiceRouteScan` | contract, source scan | **FAILS today** (24 sites) |
| (existing, changed binding) one part of a brand is admitted to another by its identity with no sign-in | `AccessFeatures.scala:53`: `Routes.service()` becomes `Routes.serviceOf("game-provider")` | contract unit | n/a |
| (existing, changed binding) the shared payments is refused anything the brand did not allow it | `AccessFeatures.scala:70`: `Routes.service()` becomes a named route | contract unit | n/a |

SC-006's second half ("every call the services make to one another today is still admitted") is
held by each service's existing integration kits, which call their neighbours' doubles, plus one
new case per changed callee: its kit calls each newly named route as each caller the table names
and expects it served (wallet `it/WalletItSuite`, players `it/SmokeSuite`, game-provider, engagement).
The backoffice's three no-bearer reads are covered in `players`' kit as `Service(brand, "backoffice")`.

### 7. Amends

- Spec 001 `contracts/routes.md:37` (the `service` row: "`Acl.allowCallers(Callers.anyInProject, <grantees>)`"
  becomes "the services the route names, and for a granted route its grantees") and `:42-43`;
  spec 001 FR-020's sentence on the service class; `features/brands/access.feature` (three scenarios, added).
- Spec 002 `contracts/` service route table: each row gains its callers; `wallet/status` loses "the project's services".
- Spec 022 FR-013 text already says "admitted in-project to `exchange`"; the code now does. FR-006 unchanged.
- Spec 008 `contracts/routes.md` service endpoint: `/roles`, `/config/{name}`, `/modules`, `/status` rows gain callers.
- Spec 003 (the `bonuses`, `known`, `spin-values` rows: `rewards`), spec 014 (`sends`: `players`),
  spec 012 (`erasure`: `players`), spec 017 (`health`), spec 004/005 (`/status`), spec 026
  `contracts/game-contract.md` (D5), spec 030 research where it says the status routes admit "the project's services".

### 8. Rollout

Services are applied one at a time per brand. **Naming callers cannot break a brand mid-apply, in
any order**, because only callees change and each names exactly its present callers: an old or a
new caller is admitted by an old callee (project-wide) and by a new callee (named). No caller
changes for FR-011. The one thing that must be true is that the table is complete; a miss is a loud
`403` on the first call, not a silent wrong answer. Order that keeps the risk smallest: the
contract first (it must publish before any service builds), then leaf callees with one caller
(`engagement`, `game-provider`, `attribution`, `support-agent`), then `players` (twelve callers of
`/roles`: if it were wrong, every operator route in the brand would answer `503 roles_unread`
within ten seconds, which is the fastest signal there is), then `wallet` last, watched.
`shared/payments` (`merchant`, `psp-gateway` status) and `shared/games` are independent of brands.

### 9. Risks and open decisions

1. **House provider's games (D5).** Options: (a) `PROVIDER_GAMES` in the games manifest, empty until
   a game is deployed [recommended: it is FR-011 applied honestly]; (b) leave `/v1/games` admitting
   any service of project `games`, recorded as the one exception, since `games` holds nothing but
   the provider and games and each handler checks ownership; (c) per-game grants. *Question for
   Trevor: (a) or (b)?* (b) makes the spec's "no route admits a caller for being in the project"
   false as written and the scan would need an allow-list entry.
2. **`backoffice` named on three `players` reads.** It is internet-facing and reads the brand's
   roles, modules and brand config by identity. Options: (a) name it [recommended; the data is not
   sensitive and one read runs in a background loop with no operator present]; (b) make the server
   send an operator's token and move the reads to operator routes (the roles read would need a
   permission every operator holds). *Trevor to confirm (a).*
3. **Unused routes (D6):** `DenyAll` now, or delete in this spec? Recommended `DenyAll`.
4. **Bigger than "small":** 24 sites across 13 services plus the contract, and every service
   rebuilds against the new contract. It is mechanical, but it is the widest change in this spec.
5. `Routes.serviceOf`'s new `require` reads `Layout.Modules` at ACL construction. `backoffice` and
   `player-site` are services of modules, so they pass. A shared project's service using
   `serviceOf` (none does today) would need its names in `Layout`.

---

## FR-012: the caller's address is the one the platform's edge saw

### 1. Verdict: REAL, and the original's rule is **not safe as it stands on ankka**

**The defect.**

- `M/services/players/src/main/scala/io/eitheror/casino/players/clients/Geo.scala:28-31`: `x-test-ip`
  from anyone, then the **first** `x-forwarded-for` entry, then `x-real-ip`. Its four users:
  `api/RegistrationRoutes.scala:163` (the registration's network and country),
  `api/SessionRoutes.scala:112` (the session's recorded address) and `:136` (the sign-in country
  check), `api/Endpoints.scala:449` (the public geo lookup).
- `M/services/ingest/src/main/scala/io/eitheror/casino/ingest/shape/Shape.scala:26` (first entry),
  read at `api/Endpoints.scala:22`; `merchant/.../cashier/CustomerFields.scala:46` takes the body's
  `customerIp`, else that `clientIp`.
- `M/services/attribution/src/main/scala/io/eitheror/casino/attribution/api/TrackEndpoint.scala:65,111`
  (first entry, else the body's `ip`; the body's `country` is also taken before the edge's header, `:63-64`).
- Spec 006 research R11 recorded the hole on kind and left it open: *"A create sending
  `X-Forwarded-For: 203.0.113.7` reached T365 as `203.0.113.7`"* (`specs/006-ingest/research.md:268-275`).

**The original's rule** (`O:substrate/casino-service/src/main/scala/io/eitheror/casino/ClientIp.scala`,
#787 `79d08a29f`), exactly:

```
testIp      = header("x-test-ip") only when CASINO_TRUST_TEST_IP_HEADER is "true" (trimmed, any case)
lastForward = header("x-forwarded-for"), split on ",", trimmed, empties dropped, LAST
result      = testIp orElse header("x-real-ip") orElse lastForward        (each header trimmed, empty = absent)
```

Its BFF forwards `X-Real-IP` and drops `X-Test-IP` unless `ALLOW_TEST_IP_HEADER=true`; both flags are
off by default and on for kind (`deploy/kind/casino-values.yaml`). The rule is safe there because
ingress-nginx **sets** `X-Real-IP` and rewrites `X-Forwarded-For` to one entry. The original's
cashier still reads the first entry (`O:substrate/merchant-service/.../CashierRoutes.scala:806-812`);
#787 did not touch it.

**What ankka does (the crux).**

| Fact | Source |
|---|---|
| The gateway is Envoy Gateway with no `ClientTrafficPolicy`: no header policy of its own | `A:kustomization/components/gateway/envoyproxy.yaml`; no `ClientTrafficPolicy` anywhere in `A:kustomization`; ankka docs `platform/networking.md`: "The gateway applies no authentication, rate limit or header policy of its own" |
| Envoy **appends** the peer it saw to `X-Forwarded-For`; what the client sent stays in front | ankka docs `reference/web-hosting.md`: "its last entry is the gateway's and the ones before it are whatever the client sent"; M's own run on kind, spec 006 R11 |
| Nothing on ankka sets or removes `X-Real-IP` or `X-Test-IP` | no occurrence of `x-real-ip` in `A` at `v0.18.0` outside tests; the runtime passes every header but its own two to the handler (`A:modules/http/.../HttpServer.scala:1015-1036`) |
| A service cannot read the connection's peer | `A:modules/http/.../HttpServer.scala:1034`: `remoteAddress = None` |
| Every M service is exposed, so `players`, `ingest` and `attribution` are each reachable **directly** from the internet as `Caller.Gateway` | `expose: true` on every service in `modules/*/module.json` and `shared/*/manifest.json` |
| The site server's call arrives at `players` as `Caller.Service(<brand>, "player-site")`, with the headers the process sent (less `X-Ankka-*`, hop-by-hop, `Host`) | docs `reference/web-hosting.md` "Calling another service"; `A:proxy-core/.../Headers.scala` `outbound`; verified by M on a local platform, spec 027 research V3 (`specs/027-frontend-sdk/research.md:333-337`) |
| The site server already forwards the right entry: the **last** of the `X-Forwarded-For` it was given, as both `x-forwarded-for` and `x-real-ip` | `M/sdk/player/src/server/context.ts:24-31`; its proxy keeps `X-Forwarded-For` only from the internet (`A:proxy-core/.../Headers.scala:60-70`) |
| A Scala service's `ServiceClient` strips `X-Forwarded-*` from what it sends | `A:modules/sdk/.../ServiceClient.scala:18-19` |

So, for the two paths:

- **(a) a public route called directly from the internet** (`Caller.Gateway`): the caller can forge
  `X-Test-IP`, `X-Real-IP` and every `X-Forwarded-For` entry but the last. The address the edge saw
  is **the last `X-Forwarded-For` entry and nothing else**. Applying the original's rule here
  (`X-Real-IP` first) reopens the hole: `curl -H 'X-Real-IP: 81.2.69.144'` straight at
  `players-<brand>.<base>` picks the country.
- **(b) a route called by the web-hosted site server** (`Caller.Service(<own project>, "player-site")`):
  the browser's address is whatever the site server says, and it says the last entry of what the
  gateway gave it. `players` can believe it **because the caller is authenticated by certificate**,
  not because of the header. Here the original's rule holds: `X-Real-IP`, else the last entry.

**Restated requirement** (FR-015): "the edge's own header" does not exist on ankka. `X-Real-IP` is
honoured only from the brand's own site server; from the internet only the last forwarded entry is.
The spec's Assumption ("the platform's edge sets its own header for the caller's address") is false
for ankka 0.18 and should be reworded.

*Not verified here:* that on eitheror's GKE installation the peer Envoy sees is the client and not a
load balancer or a node (source NAT). ankka's base manifest runs the gateway as `NodePort`; the
cloud overlay and Cloud Armor (`EDGE_PROTECTION=cloud-armor:…`, `installation/overlays/gke/settings.env`)
decide it. If a Google front end sits in front, the last entry is the front end's and the client is
the one before it. See Risks.

### 2. Decision

**One implementation in the contract**, `contract/src/main/scala/io/eitheror/casino/contract/http/CallerAddress.scala`
(beside `contract.http.Json`):

```scala
object CallerAddress:
  val TrustTestHeaderEnv = "CASINO_TRUST_TEST_IP_HEADER"          // the original's name
  def trustTestHeader(env: Map[String, String] = sys.env): Boolean // "true", trimmed, any case

  /** Services of the brand's own project whose statement of the visitor's address is believed. */
  val Forwarders: Set[String] = Set("player-site")

  def resolve(caller: Caller, ownProject: String, header: String => Option[String],
              trustTestHeader: Boolean, forwarders: Set[String] = Forwarders): Option[String]
```

Rule (each header trimmed, empty is absent; `last` = the last non-empty comma-separated entry):

| Caller | Address |
|---|---|
| any, when `trustTestHeader` | `x-test-ip` if present, else as below |
| `Service(ownProject, n)` with `n` in `forwarders`, or `Local` | `x-real-ip`, else `last(x-forwarded-for)`: the original's rule |
| `Gateway`, `Machine`, any other `Service` | `last(x-forwarded-for)` only |

Users:

- **players**: `Geo.callerAddress` is deleted; the four call sites call `CallerAddress.resolve(request.caller,
  settings.project, header, settings.trustTestAddress)`. `RegistrationRoutes`, `SessionRoutes` and
  `GeoEndpoint` are given the request's caller beside its `header` function (they take `header`
  today). `Settings` gains `trustTestAddress` from `CASINO_TRUST_TEST_IP_HEADER` (default false) and
  refuses to start when it is true and `realMoney` is true.
- **ingest**: `Shape.clientIp` becomes `CallerAddress.resolve(caller, project, header, false).getOrElse("")`;
  `x-test-ip` is never honoured (it never was).
- **attribution**: `Clicks.firstAddress` goes; `TrackEndpoint.scala:65` uses `CallerAddress.resolve(..., false)`.
  The body's `ip` and `country` are believed only when the caller is `Local` or a forwarder; from the
  gateway the address is the edge's and the country is the edge's header (`settings.countryHeader`) or none.
- **merchant** `CustomerFields.from` is unchanged: the body's `customerIp` is the merchant-key holder's
  statement about its customer, and `clientIp` is now the edge's.
- **SDK / player-site / backoffice**: no change to `visitorHeaders` (already the last entry). The
  backoffice forwards no address header (`proxy.ts:18`), correctly.

**The deposit's customer address needs one more step to be right, not just safe.** Today a deposit
is created by `players` calling `ingest` at its public address with the brand's merchant key and no
address at all (`players/.../clients/Ingest.scala:60-63`, body at `api/DepositRoutes.scala:72-80`),
so with the fix above the payment provider is sent the cluster's own egress address (the last entry
Envoy appends for `players`' pod); before the fix it was the same, since `players` sends no
`X-Forwarded-For`. To send the player's address: the SDK's `startDeposit` row gains `visitor: true`
(`sdk/player/src/core/routes.ts`), and `players` adds `customerIp` to the cashier body from
`CallerAddress.resolve` of the deposit request. That is three small edits and it makes the
provider's fraud checks see the player. Recommended, in this spec; see Risks 2.

**How a service learns its installation is marked for tests.** Installation settings reach a brand
service today as module keys the tool derives (`tools/modules/.../Values.scala:61-78`, e.g.
`ingest-url` from the overlay's `INGEST_URL`), bound to env in the module manifest
(`modules/core/module.json` `env[].key`), listed in `contract/keys.md`. So:

- `installation/overlays/dev-kind/settings.env` gains `TRUST_TEST_ADDRESS=true`; `gke` does not have it;
- `Values.derived` adds `casino-trust-test-address` = the installation's `TRUST_TEST_ADDRESS`, else `false`;
- `modules/core/module.json`: `players`' env gains `CASINO_TRUST_TEST_IP_HEADER` from that key, and the
  key is declared in `configuration`; `contract/keys.md` gains its row;
- `BrandCommands.realMoney` (the readiness refusals, `tools/modules/.../BrandCommands.scala:44`,
  `Readiness.scala:143`) refuses a real-money brand on an installation with `TRUST_TEST_ADDRESS=true`,
  naming the setting. That and `players`' own start-up refusal are the two locks.

Outside a cluster nothing sets the variable; a kit sets `Settings.trustTestAddress` directly.

**Tests and recordings that rely on these headers, and what each needs.**

| Where | Sends | After the change |
|---|---|---|
| `players/.../it/Kit.scala:199` (`registerFrom`) | `x-test-ip`, as `Caller.Gateway` | the kit's `Settings` sets `trustTestAddress = true`; unchanged otherwise. Used by spec 011's address-signal suites |
| `players/.../it/RegistrationSuite.scala:91` | `X-Forwarded-For: 203.0.113.41, 10.0.0.1` | **changes**: the address is now `10.0.0.1`; reorder to `10.0.0.1, 203.0.113.41` or assert the last |
| `players/.../it/{SessionsSuite:29, RegistrationSuite:150, LeakSuite:110, SmokeSuite:79,83}`, `features/{DevicesFeatures:38, SessionsFeatures:43, RegistrationFeatures:126}` | one entry | unchanged (first is last) |
| `players/.../clients/ClientsSuite.scala:155` | asserts first entry wins over `x-real-ip` | replaced by `contract`'s `CallerAddressSuite` |
| `players/.../port/Parity.scala:170` and `tests/port/players/a registration keeps the network address…json`; `tests/original/players-driver/scenarios.go:186` | one `X-Forwarded-For` entry, replayed as a local caller | unchanged: one entry, and a local caller is read by the original's rule. No recording is retaken |
| `ingest/.../it/CashierSuite.scala:25`, `it/LeakSuite.scala:86`, `shape/ShapeSuite.scala:28-30` | `203.0.113.9, 10.0.0.1` and asserts the first | **change** to the last; `ShapeSuite` moves to `CallerAddressSuite` |
| `ingest/.../it/LeakSuite.scala:97`, `features/RequestsFeatures.scala:26` | one entry | unchanged |
| `merchant/.../it/DepositWorkflowSuite.scala:27` | names the rule in its title | title only |
| `attribution/.../it/LandingSuite.scala:37`, `it/LeakSuite.scala:129` | two entries, first asserted | **change** to the last |
| `attribution/.../features/LandingFeatures.scala:32` | one entry | unchanged |
| `sdk/player/tests/server/session.test.ts:57-60` | already asserts the last entry is forwarded | unchanged |
| `services/backoffice/tests/unit/document.test.ts:102` | a hostile `X-Forwarded-For` is not passed on | unchanged |

No `x-test-ip` appears in `features/`, `tests/`, `sdk/`, `services/player-site` or `services/backoffice`.

### 3. Rationale and alternatives

- *Rationale:* on ankka the only thing a service can believe about a request is its caller (a
  certificate) and what the gateway appended. The rule keys on exactly those two.
- *Port the original's rule unchanged*: rejected, it is forgeable on path (a) (above).
- *Stop exposing `players`, mount it under `player-site`*: a request under a mount still arrives as
  `Gateway` with the client's headers; it removes one hostname and fixes nothing.
- *A header of M's own (`X-Client-Address`) from the site server* (spec 027 V3's fallback): the same
  trust argument with one more name; `X-Real-IP` from a named caller is the original's wire.
- *Use `CASINO_REAL_MONEY=false` as "marked for tests"*: rejected. A brand that takes no real money
  on the production installation is not a test, and the original's flag is separate and off by default.

### 4. Stored data and wire

No stored type changes: the session's recorded address and the registration's network are the same
fields with a different value. New config: installation setting `TRUST_TEST_ADDRESS`; module key
`casino-trust-test-address`; env `CASINO_TRUST_TEST_IP_HEADER` on `players`. If the deposit step is
taken: `startDeposit` gains `visitor: true` (the site server then sends `x-forwarded-for`, `x-real-ip`,
`user-agent` on that call) and the cashier create body gains `customerIp` (a field `merchant` already reads).
Attribution: the click body's `ip` and `country` are ignored from the gateway (they stay in the wire type).

### 5. Tests

| Scenario | Bound at | Level | Fails today? |
|---|---|---|---|
| `players/caller-address.feature`: a test address sent to an installation that takes real money is ignored | `players/src/test/.../features/CallerAddressFeatures.scala` (new), kit with `trustTestAddress = false`, registering as `Gateway` with `x-test-ip` | players bound features | **FAILS today** (the test address is taken) |
| … a test address sent to an installation marked for tests is the caller's address | same file, `trustTestAddress = true` | bound features | passes today |
| … a request forwarded through several hops is read at the entry the platform's edge added | same file: `X-Forwarded-For: <written>, <edge>` as `Gateway` | bound features | **FAILS today** |
| … a forged forwarded address does not change the country (register / sign in / ask where they are) | same file, three examples; also once with a forged `X-Real-IP` as `Gateway`, and once as `Service(brand, "player-site")` where `X-Real-IP` **is** believed | bound features | **FAILS today** |
| `payments/cashier.feature`: a deposit's customer address is the address the platform's edge saw, whatever the request's headers claim | `ingest/src/test/.../features/` (the cashier features suite) and `it/CashierSuite` | ingest bound features + kit | **FAILS today** |
| `attribution/landing.feature`: a click's address is the one the platform's edge saw, whatever the request claims | `attribution/src/test/.../features/LandingFeatures.scala` | attribution bound features | **FAILS today** |

Plus `contract/src/test/.../http/CallerAddressSuite.scala`: the table of section 2 case by case, and
the original's `ClientIpSpec` cases carried over for the forwarder/local row; `tools/modules`
`ValuesSuite` (the derived key) and `ReadinessSuite` (the real-money refusal).

### 6. Amends

- Spec 008: research (the `resolveClientIp` port, `specs/008-players/tasks.md:512` "the network address
  from `X-Forwarded-For`'s first entry"), FR-006 (geo lookup), the registration and session FRs that
  record an address; R15's environment list gains the variable.
- Spec 006: research R11's open decision (`research.md:268-275`) is closed the other way (the last
  entry); `contracts/merchant.md` (`clientIp`); `spec.md` and `README` lines that say "first".
- Spec 012: research (`research.md:120`, "the first `X-Forwarded-For` entry"), FR-006/FR-010.
- Spec 027: `contracts/site-server.md:16` stays true; add that `players` believes it from
  `player-site` only; `startDeposit` gains `visitor` if the deposit step is taken.
- Spec 001: the installation settings table (FR-034 to FR-039) gains `TRUST_TEST_ADDRESS`; spec 021
  `contracts/values.md` the derived key.
- This spec: FR-012's wording and the Assumption about "the edge's own header".

### 7. Risks and open decisions

1. **What the gateway's last entry is on GKE** (not verifiable from here). If a Google front end or
   a node NAT is the peer Envoy sees, every player appears to come from one address and geo-blocking
   refuses or admits everyone. *Trevor: confirm on the gke installation (one request, read what
   `players` logs or what `psp-stub` is sent), before a real-money brand.* If a trusted front end is
   in front, the right fix is ankka's (an Envoy `ClientTrafficPolicy` with the trusted hop count),
   not a longer rule here.
2. **The deposit's customer address** (section 2). Options: (a) make `ingest` read the last entry
   only, which satisfies the scenario and sends the provider the cluster's address, as today;
   (b) also carry the player's address from the site server through `players` as `customerIp`
   [recommended]. *Trevor to choose.* (b) is small but touches the SDK, `players` and one scenario more.
3. **A brand's own site under another service name.** `Forwarders` is `player-site`. A site builder
   who deploys the SDK's server under another name gets no country for anyone until it is named.
   Options: (a) the constant [recommended now: one site exists]; (b) a module key listing forwarders.
4. **`X-Test-IP` through the site server.** `visitorHeaders` never forwards it, so an end-to-end
   test through `player-site` cannot vary the address even on a test installation. The original's
   BFF has `ALLOW_TEST_IP_HEADER` for that. Not needed by any test in M today; left out.
5. The body's `ip`/`country` on a click being ignored from the gateway changes what a landing page
   that posts them directly gets recorded. The drift file flagged them; confirm no brand's page relies on it.

---

## FR-014: the operators' realm locks out a guesser; sign-in events kept ninety days

### 1. Verdict: REAL

- `M/brands/_realm/eitheror-operators.json` top-level keys are `realm, displayName, enabled, sslRequired,
  registrationAllowed, resetPasswordAllowed, verifyEmail, passwordPolicy, roles, clientScopes,
  defaultDefaultClientScopes, clients, components`: no brute-force key and no events key at all.
- `O:substrate/substrate-iam/src/main/resources/keycloak-realms/eitheror-operators.json` at `origin/main`
  carries `bruteForceProtected: true, failureFactor: 5, waitIncrementSeconds: 60, maxFailureWaitSeconds: 900,
  minimumQuickLoginWaitSeconds: 60, maxDeltaTimeSeconds: 43200, eventsEnabled: true,
  eventsExpiration: 7776000, adminEventsEnabled: true`, and `eventsListeners: ["jboss-logging"]`.
- `M/brands/_realm/casino-template.json` differs from the original's by one line
  (`diff`: `18d17 <   "eventsExpiration": 7776000,`): it has the lockout and `eventsEnabled` already.
- #890 (`e733bff55`) added `eventsExpiration` to both files and a realm-sync step that `PUT`s, to every
  realm but `master`, `{"bruteForceProtected":true,"permanentLockout":false,"failureFactor":5,
  "waitIncrementSeconds":60,"maxFailureWaitSeconds":900,"maxDeltaTimeSeconds":43200,
  "minimumQuickLoginWaitSeconds":60,"quickLoginCheckMilliSeconds":1000,"eventsEnabled":true,
  "eventsExpiration":7776000}` on every install and upgrade, because *"the realm JSON only applies
  when a realm is created"*.
- The same is true here: `Realm.ensure` "creates what is missing; changes nothing that exists"
  (`M/tools/modules/src/main/scala/io/eitheror/casino/modules/Realm.scala:271-288`). So a realm an
  installation already holds would not get the change from the files alone.

### 2. Decision

**The files.**

`brands/_realm/eitheror-operators.json`, add at the top level (after `passwordPolicy`):

```json
"bruteForceProtected": true,
"permanentLockout": false,
"failureFactor": 5,
"waitIncrementSeconds": 60,
"maxFailureWaitSeconds": 900,
"minimumQuickLoginWaitSeconds": 60,
"maxDeltaTimeSeconds": 43200,
"quickLoginCheckMilliSeconds": 1000,
"eventsEnabled": true,
"eventsExpiration": 7776000,
"adminEventsEnabled": true,
```

(the nine keys of the original's file, plus `permanentLockout` and `quickLoginCheckMilliSeconds`,
which the original's realm-sync sets and are Keycloak's defaults: written so the file says what the
realm is.) `eventsListeners` is left to Keycloak's default (`jboss-logging`), as M's file has none.

`brands/_realm/casino-template.json`: copy the original's file again, as its README instructs. The
result is one added line, `"eventsExpiration": 7776000,` after `"eventsEnabled": true,` (line 18).

**An existing realm.** The modules tool converges it, as it already converges a realm's roles and
the backoffice client:

- `RealmAdmin` gains `updateRealm(realm: String, patch: String): Unit` (`PUT /admin/realms/{realm}`
  with only the keys named, as the original's realm-sync does); `KeycloakAdmin` and `InMemoryRealms`
  implement it;
- `Realm.SignInProtection`: the ten keys of #890's `SETTINGS`, as one JSON object in code;
- `Realm.protect(admin, realm): Vector[String]`: reads `realmSettings(realm)`, and when any of the
  ten differs sends one `updateRealm` with those that differ; returns
  `realm <name>: <key> set to <value>` per key; a second run finds nothing to do;
- `Realm.ensure` calls it for `eitheror` and for `casino-<slug>` after the create steps. `ensure` is
  what `ankka casino realm <slug>`, `ankka casino apply <slug>` (local) and `Apply` run
  (`BrandCommands.scala:144`, `LocalApply.scala:112`, `Apply.scala:124`), so an installation gets the
  change the next time any brand's realm step runs. Its doc comment ("changes nothing that exists")
  is amended to name this one exception.

`master` is not touched (M's tool never manages it; the original gives it events only and no lockout
on purpose, since its own jobs sign in there).

### 3. Rationale and alternatives

- *Files only*: rejected; it fixes new installations and leaves the one that exists as it is, which
  is exactly what #890 found in production.
- *A one-off script*: rejected; the original chose "on every install/upgrade" because the settings
  had drifted from the file once already.
- *Converge the whole realm representation*: rejected; the tool's rule is to leave an operator's
  changes alone, and ten keys is the scope of the finding.

### 4. Stored data and wire

None in any service. Two realm files; the realm's own settings in Keycloak.

### 5. Tests

Both scenarios can be bound with no Keycloak, in `tools/modules` (its `ModulesFeatures.scala`
already drives `InMemoryRealms`, `:372-379`); `contract`'s `AccessFeatures` lists them in
`ranElsewhere`, as it does the two scenarios other suites own.

| Scenario (`features/brands/access.feature`) | Bound at | How | Fails today? |
|---|---|---|---|
| an operators' realm refuses further sign-ins after repeated failures and keeps its record of sign-ins for ninety days | `tools/modules/src/test/.../AccessRealmFeatures.scala` (new, `GherkinSuite("features/brands/access.feature")` with every other scenario in `ranElsewhere`) | "the operators' realm of a new installation" = `Realm.ensure` on an empty `InMemoryRealms`, then read the imported JSON: `bruteForceProtected`, `failureFactor == 5` ("fails five times in a row"), `permanentLockout == false` and `maxFailureWaitSeconds == 900` ("refused for a time"), `eventsEnabled`, `eventsExpiration == 7776000` | **FAILS today** |
| a brand's player realm keeps its record of sign-ins for ninety days | same file | `Realm.render(Realm.template(root), slug, …)`: `eventsEnabled` and `eventsExpiration == 7776000` | **FAILS today** |

Plus, in `tools/modules` unit suites (a new `RealmProtectionSuite`, beside `RealmPlayersSuite`): an
existing realm with none of the keys gets one `PUT` naming all ten; one already protected gets no
call; one with `failureFactor: 10` (the original chart's old default) gets that key alone.

What these do not show is Keycloak refusing the sixth sign-in; that is Keycloak's behaviour for
these settings and is not re-tested here.

### 6. Amends

Spec 001: FR-019/FR-022 (the realms) and research R6; `brands/_realm/README.md` (the operators' realm
now carries the lockout; "never overwrites one that exists" gains the exception);
`installation/README.md` ("imports it … when it is missing"). Spec 032 is not amended: it changes
roles, not realm settings.

### 7. Risks and open decisions

1. **Partial `PUT /admin/realms/{realm}`** is what the original runs against its Keycloak and what M
   probed for clients on 24.0.5 (`Realm.scala:35-38`), but M has not probed it for a realm. *Probe
   once on the dev installation before relying on it*; the fallback is read, merge the ten keys,
   `PUT` the whole representation.
2. **Vendor-served installations.** There `ankka casino apply` refuses and the vendor's agent applies
   modules (`installation/README.md`); the realm step is then `ankka casino realm <slug>`, run by a
   person. *Trevor: is that command part of the gke runbook today?* If not, the existing `eitheror`
   realm on gke keeps no lockout until someone runs it. Recommended: run `ankka casino realm` for one
   brand as this spec's rollout step and record it in `quickstart.md`.
3. An operator who deliberately loosened a setting in the admin console has it set back on the next
   realm step. That is the intent (#890), and worth one line in the README.

---

## Files the build is expected to touch

**contract**
- `contract/src/main/scala/io/eitheror/casino/contract/access/Routes.scala` (remove `service`, `projectOrPaymentsOperator`; `serviceOf` check; `granted`; `serviceNamed` with names)
- `contract/src/main/scala/io/eitheror/casino/contract/http/CallerAddress.scala` (new)
- `contract/src/test/scala/io/eitheror/casino/contract/access/{RoutesSuite,Requests,ServiceRouteScan(new)}.scala`
- `contract/src/test/scala/io/eitheror/casino/contract/http/CallerAddressSuite.scala` (new)
- `contract/src/test/scala/io/eitheror/casino/contract/steps/AccessFeatures.scala`
- `contract/access/routes.md`, `contract/keys.md`; the contract's version

**wallet**: `api/ServiceEndpoint.scala`, `WalletService.scala`, `src/test/.../features/RouteFeatures.scala`, `it/WalletItSuite.scala`

**players**: `api/Endpoints.scala` (service endpoint ACLs; geo lookup), `api/RegistrationRoutes.scala`, `api/SessionRoutes.scala`, `clients/Geo.scala` (drop `callerAddress`), `Settings.scala`, `api/DepositRoutes.scala` (if `customerIp`), tests: `features/CallerAddressFeatures.scala` (new), `it/{Kit,RegistrationSuite,SmokeSuite}.scala`, `clients/ClientsSuite.scala`

**game-provider**: `api/Endpoints.scala` (`:100`), its kit
**kyc**: `api/ServiceEndpoint.scala`
**responsible-gambling**: `api/Endpoints.scala` (`:217-220`)
**payouts**: `api/ServiceEndpoint.scala`
**rewards**: `api/RewardsEndpoint.scala` (`:31`)
**engagement**: `api/SendEndpoint.scala`
**exchange**: `api/ServiceEndpoint.scala`
**support-agent**: `api/ServiceEndpoint.scala`
**attribution**: `api/AttributionEndpoint.scala`, `api/TrackEndpoint.scala`, tests `it/{LandingSuite,LeakSuite}.scala`, `features/LandingFeatures.scala`
**ingest**: `shape/Shape.scala`, `api/Endpoints.scala`, tests `shape/ShapeSuite.scala`, `it/{CashierSuite,LeakSuite}.scala`, the cashier features suite, `README.md`
**merchant**: `api/Endpoints.scala` (`:157`), `it/DepositWorkflowSuite.scala` (title)
**psp-gateway**: `api/OutcomesEndpoint.scala` (`:52`)
**provider** (if D5): `edge/games/GamesEndpoint.scala`, its settings, `shared/games/manifest.json`
**sdk/player** (if the deposit step): `src/core/routes.ts`, its route test

**tools/modules**: `Realm.scala` (`RealmAdmin.updateRealm`, `protect`, `ensure`; `KeycloakAdmin`, `InMemoryRealms`), `Values.scala` (derived key), `BrandCommands.scala` / `Readiness.scala` (real-money refusal), tests `AccessRealmFeatures.scala` (new), `RealmProtectionSuite.scala` (new), `ValuesSuite.scala`, `ReadinessSuite.scala`, `Spec001RenderSuite` fixtures if the rendered env is asserted

**brands / modules / installation**: `brands/_realm/eitheror-operators.json`, `brands/_realm/casino-template.json`, `brands/_realm/README.md`, `modules/core/module.json` (`players` env and the key), `installation/overlays/dev-kind/settings.env`, `installation/README.md`

**features and specs**: `features/brands/access.feature`, `features/players/caller-address.feature`, `features/payments/cashier.feature`, `features/attribution/landing.feature` (already written); `specs/034-drift-corrections/{spec.md (FR-012 wording, the Assumption), research.md}`; the amended lines of specs 001, 002, 003, 006, 008, 012, 014, 017, 021, 022, 026, 027, 030

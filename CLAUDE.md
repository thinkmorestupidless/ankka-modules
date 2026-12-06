# ankka-modules — agent context

Until 2026-10-21 `ankka-casino`. The brain's decision 0055 renames it and lays it out as a core and
product modules (casino, predictions, pool) run from ankka-vendor; spec 021 builds that shape, and
the specs before it describe the earlier one.

eitheror's casino and payments verticals, rebuilt as domain services on
[ankka](../../thinkmorestupidless/ankka) and operated with the ankka runtime. This replaces the
generic twin substrate (concepts, TL functions, Go action handlers, Neo4j, Cloudflow) that
`eitheror-platform` runs today. The eitheror brain is loaded from the parent directory's
`CLAUDE.md`; this file adds what is specific to this repository.

## Read first

- `brain/projects/ankka-modules.md` (in the eitheror brain) — status, people, decisions.
- The plan: [eitheror on ankka: casino and payments build plan](https://claude.ai/code/artifact/d8568586-5a81-465f-a8d5-a87722d235c1)
  — projects, services, component tables, topic contract, phases. Decisions live in its comment threads.
- The platform features it depends on: [ankka core features for eitheror](https://claude.ai/code/artifact/568e0f36-01dc-45f0-a2f2-1ba40ae93623)
  and ankka specs 038–044 (`ankka/specs/`, on their branches until merged).
- `.specify/memory/constitution.md` — the rules every spec here is held to.
- `GLOSSARY.md` and `features/` — the domain's words and what the system does now.

## The original

`~/Documents/projects/eitheror/eitheror-platform` is the running, real-money original (Spinvibe).
Its behaviour is the specification (constitution I). When writing a spec for a service here, read
the original's code for that capability, not only the plan: `substrate/<name>-service/`, the TL
packs under `tl/`, the Go handlers, and `specs/` (its own spec-kit history, numbered into the 200s).
`~/Documents/projects/eitheror/platform` is an older, different repository; ignore it.

## Specs, in build order

| Spec | Project (one per brand, named by its slug; shared projects named) | Service or capability | Language |
|---|---|---|---|
| 001 | all | brands and projects: layout, manifests, topic contract, realms, the port method | — |
| 002 | brand | wallet | Scala |
| 003 | brand | game-provider (ST8; the generic provider API was a stub and is dropped) | Scala |
| 004 | shared `payments` | merchant (hierarchy, deposit workflow; serves `ingest` and `psp-gateway` only) | Scala |
| 005 | shared `payments` | psp-gateway (nine adapters; ConnecX dropped) | Scala |
| 006 | shared `payments` | ingest (the merchant-facing edge: cashier routes under a merchant key) | Scala |
| 007 | brand | payouts | Scala |
| 008 | brand | players | Scala |
| 009 | brand | kyc | Scala |
| 010 | brand | responsible-gambling | Scala |
| 011 | brand | rewards | Scala |
| 012 | brand | attribution (the affiliate protocol a brand emits) | Scala |
| 013 | shared `programme` | affiliate-programme (accounts, plans, ledger, payouts, portal) | Scala |
| 014 | brand | engagement (CRM, suppression, transactional sends, push, presence) | Scala |
| 015 | brand | reporting (views, dashboard, day-end, compliance exports) | Scala |
| 016 | brand | public-api (the brand's read-only REST API, admitted by access keys its operators create; the `public-api` module) | Scala |
| 017 | brand | support-agent (Motoko on ankka's agent model; off per brand by default) | Scala |
| 018 | shared `reasoner` | audit (proposals are not carried over) | Scala |
| 019 | all | the Spinvibe migration | — |
| 020 | `tools` | game-provider-simulator: ST8's protocol, scripted, for parity and failure tests | Scala |
| 021 | all | core and modules: module manifests in ankka-vendor's format, a brand's values, the modules tool (amends 001) | — |
| 022 | brand | wallet primitives: reservations, settlement, payouts and non-player accounts | Scala |
| 023 | brand | the predictions module: `markets` and `exchange` on ankka-predictions' libraries (built) | Scala |
| 026 | shared `games` | provider: eitheror's own game provider, ST8's protocol, on the `provider-core` library it shares with 020 (amends 001, 003, 009, 020) | Scala |
| 027 | brand | the player SDK (`sdk/player`) and the reference player site, the module `player-site` (web-hosted; amends 002, 003, 008, 021) | TypeScript |
| 029 | all | an installation's values live with the installation: its settings, a tenant's values and its version lock (`modules.lock`) read from the installation's directory (`--installation-dir`); `apply` brings a tenant to its lock and records each module moved on `platform.modules` through players' `modules.record` route; the platform's facts and version only from `GET /installation`; one test mark, `TEST_INSTALLATION` (amends 001, 021, 031, 034) | Scala |
| 030 | brand (the `backoffice` module) | the backoffice, one per brand: every operator capability of the original, reworked from its use; calls the owning services as the signed-in operator; permissions, and roles as bags of them kept by the brand (amends the constitution) | TypeScript (web), Scala (sign-in, preferences) |
| 031 | all | every service on ankka 0.18.0; the player routes of nine services described, kept (`openapi.player.json`) and held; the SDK's route tables and shapes generated from them (amends 001, 027) | Scala, TypeScript |
| 032 | all | per-brand realm roles: a role holds in one brand, named `<role>@<slug>` (`contract.access.BrandRoles`); a brand's giving is recorded by merchant and put in force by its `BrandRolesApplier`; applying a brand carries old roles over (amends 001, 013, 016, 019, 023, 030) | Scala, TypeScript |
| 034 | all | drift corrections, money and security, from the original at `3eac7e33a`: service routes name their callers, the caller's address from the edge's end of the forwarded chain, Gigadat's source addresses, a capture superseding a failed or abandoned deposit, an over-limit capture credited with a case, the kind of game at launch, free rounds' `finished` and paid winnings, the realm's brute-force and event settings (amends 001 to 005, 008, 010 to 012, 014, 017, 020 to 022, 026, 027, 030) | Scala, TypeScript |

## Working here

- The root build holds two things: `contract/` (`io.eitheror:casino-contract`: the facts on every
  topic, money in minor units with keys, the six route classes, the personal-data markers, the
  recording replayer) and `tools/modules/` (the modules tool, `ankka casino` under ankka 056: it
  validates and renders module manifests and a brand's values, and applies locally where there is no
  vendor). `just build`, `just test`, `just schemas`, `just modules …`, `just it` (integration, on
  purpose only: it creates projects on the installation `ANKKA_URL` names).
- A service is one sbt build of its own under `services/<name>/` (`ankka init`), depending on the
  published contract (`sbt contract/publishLocal`). It declares ACLs only through
  `contract.access.Routes`, money only through `contract.money`, facts only through `contract.facts`.
  `just service <name> <sbt task>` publishes the contract and runs the task in that build;
  `services/game-provider/` is the first (its `README.md` has the components and the suites). Its
  integration suites need Docker. Every service and the contract are on one ankka version (0.18.0,
  spec 031), because a platform runs only its own minor version and the one below. In ankka no two
  endpoints may share a prefix, so a service groups its endpoints by prefix and sets each route's
  audience with `withAcl`.
- A player route says what it is (spec 031): `described(_.summary(…).body[A].answers[B](200).refuses(404,
  "code, …").query[String]("name").tag("player")) { route }`, with the shapes a route builds by hand
  as case classes in the service's `api/Described.scala`, and its JSON answered as `contract.http.Json`
  so the description says `application/json`. `just describe <service>` writes
  `services/<service>/openapi.player.json`, the kept description (strict: a tagged route that states
  no answer fails it); `just describe-check <service>` and the service's CI job fail when the routes
  and the kept file differ, naming the operations. Nine services keep one: players, wallet, ingest,
  game-provider, kyc, responsible-gambling, rewards, engagement, support-agent. A service's kit is
  held to it (`it/Kit.scala`, the `Held` trait): any test that gets an answer the description does
  not allow fails. `port/DescriptionSuite` checks the description against every recording under
  `tests/port/`, and the player routes no recording calls are kept by name in
  `tests/port/unrecorded-player-routes/<service>.txt`; the suite fails when the list is stale.
- The SDK's module clients are generated from those descriptions (spec 031): per module,
  `selection.ts` (by hand: which operation each row is) gives `routes.ts` and `shapes.ts`
  (`just player-sdk-generate`; never edited), and `client.ts` is the mapping alone.
  `just player-sdk-test` and CI fail when they are out of date. After changing a player route:
  `just describe <service>`, then `just player-sdk-generate`.
- The backoffice (spec 030) is the brand's `backoffice` module, two services. `services/backoffice/`
  is the one service that is not an sbt build: TypeScript, web-hosted (`hosting: "web"`), a React
  page and the Node server that signs the operator in and calls the owners as them, only through the
  rows of `src/server/routes.ts` (`npm run owners` makes the typed clients from it). Its README says
  how to run and test it. `services/backoffice-state/` (Scala) keeps the sign-ins and preferences.
  `just backoffice-test`, `backoffice-features` (the scenarios over the service doubles),
  `backoffice-a11y`, `backoffice-run`, `backoffice-contract` (copies the contract's published
  permissions and currencies into the page), `backoffice-state-it` and `backoffice-spike` (the V1
  probe) drive them; `backoffice-seed`, `backoffice-it` and `backoffice-record-original` seed a
  running brand, run the integration suites against it and record the original's screens; the suites
  wait on spec 033's ephemeral GKE installation, as kind on one machine is too small for a brand.
- The module model (spec 021, decision 0055): a brand project runs `core` and the modules its
  entitlement at ankka-vendor names. Each module is one manifest, `modules/<module>/module.json`, in
  the vendor's format (the schema is vendored in `tools/modules/src/main/resources/`); a brand
  supplies only its values, `brands/<slug>/values.json` for the local installation's brands (goldvibe,
  guyanabet) and `<dir>/tenants/<slug>/values.json` in a real installation's directory (spec 029); the
  vendor's agent applies modules in the brand's project. Local mode (`just modules apply … --installation
  dev-kind`) plays the agent where there is no vendor. One `v*` tag publishes every module and moves no channel; a person moves
  the channel (`modules/README.md`). `just modules render <slug>` shows what a brand would run.
- A brand's values and the modules' manifests, and `shared/<project>/manifest.json` for the shared
  projects, are how anything is deployed. A real installation is a directory outside this repository
  (spec 029, `installation/README.md`), named with `--installation-dir <dir>` or
  `CASINO_INSTALLATION_DIR`: `casino/settings.env`, and per tenant `tenants/<name>/values.json` and
  `modules.lock`, the version lock (`{"modules":{"core":"0.3.0",…}}` for a brand, `{"version":"0.3.0"}`
  for a shared project). On a directory `apply` requires the lock and applies exactly its modules at
  its versions (each release's manifest read from its tag `v<version>`; a build `0.0.0-t<run>-<attempt>`
  only where `TEST_INSTALLATION=true`); `status` prints `differs`, `missing` and `unlocked` lines and
  exits 1 on any. Before its first write, `apply` from a lock signs the person in by device code
  through the operators' realm's public client `casino-cli` (token in memory only) and, before writing
  each module it moves, posts it to players' `POST /v1/casino/brands/<slug>/modules/changes` (permission
  `modules.record`, `platform_admin` only), which publishes it on `platform.modules` (core with no
  `players` running is posted once its services are Ready); it prints `recorded <m> applied|moved …` or
  `failed recording <m>: …` (exit 1; the apply stops there, nothing undone). Tests that
  apply from a lock pass `recorder = Some(InMemoryRecorder(cp))` to `Main.run`.
- Whether a brand may take real money is decided from the control plane's `GET /installation` alone
  (spec 029 FR-015; ankka 0.18.0 reports backups, `broker`, `retention` and `erasure`), and the
  platform's version for the runtime check likewise (FR-020: `render` and `validate` say it was not
  checked); a fact not reported is unmet, so the tool is as strict as the vendor's agent. The
  settings hold only the casino's own: `validate` refuses a line restating a reported fact (the eight
  of FR-015 and `PLATFORM_VERSION`), one the platform's own overlay sets, and `TRUST_TEST_ADDRESS`,
  renamed `TEST_INSTALLATION`. A real-money brand on an installation marked for tests is refused
  before any fact is read. The tool's suites use `InMemoryControlPlane`, which reports platform
  0.18.0 by default; the fixtures under `tests/fixtures/installations/` hold settings and, beside
  them, what each reports (`installation.json`).
- The player SDK (spec 027) is TypeScript in the npm workspace at the root (`npm ci`):
  `sdk/player/` (its `README.md` says what a site builder does) and `services/player-site/`, the
  reference site, a web-hosted service built from the root (`Dockerfile.dockerignore` admits only
  the workspace). A page reaches the brand only through the SDK's behaviours (eslint and
  `tests/imports.test.ts` hold it); `just player-sdk-test`, `player-sdk-features`,
  `player-site-features` (playwright over the built site and the doubles) and `player-site-run`.
- A service route names its callers (spec 034): `Routes.serviceOf(…)`, `serviceNamed`, `granted`, or an
  operator ACL, never a whole project; `contract`'s `ServiceRouteScanSuite` fails on any route that admits
  a caller for being part of the brand alone. The caller's address is `contract.http.CallerAddress`
  (the last forwarded entry; `X-Real-IP` only from a local caller or the brand's `player-site`;
  `X-Test-IP` only under `CASINO_TRUST_TEST_IP_HEADER`), never a header read by hand. The modules tool
  refuses a real-money brand on an installation marked for tests, or with an unsigned provider
  (Gigadat) configured and no source addresses for it.
- `tests/original/` records the original (`README.md` there); `tests/port/<service>/` holds the
  recordings a service's parity tests replay.
- The `ankka@ankka` plugin must be installed (`/plugin install ankka@ankka`) for `ankka-port` and
  `ankka-inspect`.

- Spec-kit with the bdd extension: `/speckit-specify` writes a spec, `/speckit-bdd-features` moves
  its scenarios into `features/`, `just features` checks them (needs `uv`).
- Build services with the `ankka@ankka` skills plugin and `ankka init`; port with `ankka-port`
  (record the original locally, write `surface.md` and a spec from the recordings, keep one parity
  test per recording) and check a running service with `ankka-inspect`.
- Scala by default; British spelling; `eitheror` lowercase; money in minor units as `Long`.
- The first service is `services/wallet/` (spec 002); its README says how to run and test it, and
  `just wallet-test`, `wallet-it`, `wallet-perf` and `wallet-run` drive it. Its pattern for the next
  services: a pure domain package ported from the original with the original's own tests, an entity
  that records what that package decides, one endpoint per prefix with the brand in it, codecs from
  `WalletCodecs` for stored types, a workflow per keyed command at the caller (`start` as the atomic
  claim, the outcome in its state, the endpoint polling it) with the wallet keeping only recent keys,
  and suites at three levels (unit kit, bound features, the integration kit over Postgres).

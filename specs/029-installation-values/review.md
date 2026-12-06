# Review: spec 029, an installation's values live with the installation (5e8330f8...HEAD, 27 commits)

**Verdict:** Request changes. One blocking finding: the first lock apply on any installation cannot sign the operator in. Fix it, or state the precondition and check it, and this can merge. The should-fix items are expected before merge or answered with a reason.

**What it does:** The modules tool gets a second root, the installation's directory (`--installation-dir`, `CASINO_INSTALLATION_DIR`). Each tenant's values and its version lock (`modules.lock`) are read from there. `apply` on a directory brings a brand or shared project to its lock and refuses a bad lock before any call. `status` names every difference from the lock. `apply` records each module it moves on `platform.modules` through a new operator route in `players`, signed in as the person by device code. Readiness and the platform's version now come only from `GET /installation`. The settings file may no longer restate platform facts. `TEST_INSTALLATION` replaces `TRUST_TEST_ADDRESS`. The `gke` overlay leaves the repository.

**Should it exist:** Yes. Without it, the first real brand needs either an installation's addresses committed here or a version list typed on the command line. The design is sound: a second root behind one `Where` type, the lock checked before any call, and readiness from a single source. It follows the spec and the plan.

**Read:**
- Read in full: `Where.scala`, `Settings.scala`, `Lock.scala`, `LockStatus.scala`, `ModuleRecorder.scala`, `services/players/.../modules/ModuleChanges.scala` and `ModuleChangesSuite.scala`, `specs/029-installation-values/handover/gke/*`, and spec.md, plan.md and tasks.md.
- Read every hunk: `Main.scala`, `LocalApply.scala`, `BrandCommands.scala`, `Readiness.scala`, `Runtimes.scala`, `Installation.scala`, `Realm.scala`, `Render.scala`, `Values.scala`, `Apply.scala`, `InMemoryControlPlane.scala`, `OperatorPermissions.scala`, `PlatformModules.scala`, the `players` route and `OperatorSuite`'s new case, `RolesFeatures`, `CLAUDE.md`, the lock schema and `platform.modules.v1.json`.
- Read in part: research.md (R7, "Found during implementation", "For spec 033"), quickstart.md, the `tools/modules/README.md` connection notes and the casino-cli client in `brands/_realm/eitheror-operators.json`.
- Opened outside the diff: `modules/core/module.json` (the `platform.modules` topic and grants), `Layout.Modules`, `justfile`'s `modules` recipe, `specs/034-drift-corrections/REVIEW.md`.
- Skimmed: the amendments to specs 001, 021, 031 and 034 (prose); the test fixtures' `installation.json` and `settings.env`; the backoffice's generated permission list.
- Not read line by line: the bodies of `InstallationFeatures`, `WhereSuite`, `LockSuite`, `ReadinessSuite` and `RenderSuite`. I read their test names and ran them.

**Size:** 126 files, +5875 −936. About 1800 lines are spec prose. The Scala is about 3800 lines, roughly half of it tests. That is far past the size where a reader still finds defects reliably. A split this review would accept, along the plan's own order of work:
1. `Where`, `Settings`, `Installation`, and US1 (T004–T013).
2. The lock with `render`, `apply` and `status` (T014–T020).
3. The `players` route, the permission and the recorder (T021–T023).
4. Readiness from the control plane only (T024–T027).

The work is already done in one branch, so this is a note for the next spec, not a request to split this one.

## Blocking

- `tools/modules/src/main/scala/io/eitheror/casino/modules/Main.scala:273` — issue (blocking): `apply` from a lock signs the person in through the `casino-cli` client in the operators' realm before its first write. Nothing creates that client before that point:
  - `apply` creates the client in its realm step (`Realm.ensure` → `ensureCli`, `Realm.scala:385`), and that step runs after every module.
  - On an installation whose operators' realm predates this change, the client does not exist, so Keycloak refuses the device code. The apply stops with `refused the operator's sign-in: Keycloak refused casino-cli's device code (401) …`.
  - On a new installation the operators' realm does not exist at all. Even once it does, no operator holding `platform_admin` exists in it to sign in.

  So SC-001 ("a new brand is applied … by adding one directory … and running the tool") does not hold the first time on any installation. Nothing in `tools/modules/README.md`, `installation/README.md`, quickstart or the handover README says to run `realm <slug>` first, or to create an operator. The in-memory recorder hides this from every suite. Quickstart §3, the only end-to-end run against Keycloak, was not run.

  Suggestion:
  - When a lock is applied and a Keycloak administrator is available, bring the operators' realm and `casino-cli` up to date before calling `signIn`. The calls are the ones `Realm.ensure` already makes for the operators' realm.
  - When no administrator is available, refuse before the sign-in with a line saying to run `realm <slug>` first.
  - Either way, state in `tools/modules/README.md` and the handover README that a person holding `platform_admin` must exist in `eitheror-operators` before the first lock apply.

  Resolved: from a lock that changes something, `apply` makes the operators' realm and `casino-cli` before the sign-in (`Realm.ensureOperators`, the realm step's calls) when a Keycloak administrator is available; without one, Keycloak's device-code refusal for want of the client or realm (`401 invalid_client`, `404`) is refused before any write as `refused the operator's sign-in: the operators' realm has no casino-cli client; run realm <slug> first`. The tools README, research R7 and quickstart §3 say the signer holds `platform_admin` in `eitheror` and that no tool step creates that person: the Keycloak administrator makes the first one once the realm exists (`local/guyanabet/operator-token.sh` locally), and the backoffice invites the rest. 7ff54c33, 1d4fefa5

## Should fix

- `tools/modules/src/main/scala/io/eitheror/casino/modules/Lock.scala:103-104` — issue (non-blocking): `Lock.parse` calls `Version.parse(...).get` after schema validation, but the schema's build pattern (`0\.0\.0-t[0-9]+-[0-9]+`) admits values that `Version.parse` cannot hold. A run id longer than a `Long`, or an attempt longer than an `Int` (`"0.0.0-t99999999999999999999-1"`), passes the schema. `toLongOption`/`toIntOption` then return `None`, and `.get` throws `NoSuchElementException`. `Main.main` catches nothing, so a hand-written lock crashes `validate`, `render` or `apply` with a stack trace instead of a refusal naming the entry. Suggestion: `Version.parse(...).toRight(s"$at: '$text' is not a version …")`, folded into the same `Left(Vector[String])`. Alternatively, bound the digits in the schema (`[0-9]{1,18}`, `[0-9]{1,9}`) so both agree. Add one `LockSuite` case.

  Resolved: a version `Version.parse` cannot hold is refused naming the entry, in the schema's words; `LockSuite` case added. 8e18324f

- `tools/modules/src/main/scala/io/eitheror/casino/modules/Main.scala:273-275` — issue (non-blocking): the sign-in happens whenever a lock is present, even when `ModuleRecorder.records` is empty, which means the lock changes nothing. Re-applying a brand to push changed values, hostnames or the realm then waits on a browser sign-in for no record at all. Spec 033's CI apply hits the same wall even on a no-op run. Suggestion: sign in only when `records.nonEmpty`. Otherwise pass `(_, _, _) => None` and print nothing about a sign-in.

  Resolved: the sign-in, and the realm step before it, happen only when `ModuleRecorder.records` is non-empty; `LocalApplySuite` covers a re-apply that records nothing. 7ff54c33

- `specs/029-installation-values/handover/gke/` — todo: the move keeps the production installation's hostnames (`auth-casino.eitheror.io`, `psp-gateway-payments.eitheror.io`, and so on) and `casino-edge-policy` in this repository, under `specs/`. FR-004 says no file here may name them. SC-004's search excludes `specs/`, so the check passes while the requirement does not hold. The handover README also says the four `PAYMENTS_OPERATOR_CONSOLE_URL`/`AFFILIATE_*`/`PROGRAMME_PUBLIC_URL` values are guesses to confirm. Suggestion:
  - Delete `handover/gke/` in the change that follows the person's move to `ankka-deployments`, and record that as a follow-up task in tasks.md.
  - Alternatively, say in FR-004 that `specs/` is excepted until the handover lands, so the spec and the search agree.

  Resolved: the handover README, tasks.md's *Notes* (a follow-up for Trevor) and spec.md beside FR-004 say the folder is FR-004's one exception and is deleted in the change that adds it to `ankka-deployments`. d09b652e

## Nits

- `tools/modules/src/main/scala/io/eitheror/casino/modules/Lock.scala:130-146` — nitpick (non-blocking): `GitReleases.git` has three weaknesses:
  - It maps git's English stderr (`invalid object name`, `does not exist in`, `unknown revision`) to refusals, but does not set `LC_ALL=C` on the process. A localised git turns "no tag" into `Failed(...)`.
  - It reads stdout to the end before stderr. A large stderr blocks the process.
  - Nothing bounds the wait.

  Suggestion: `pb.environment().put("LC_ALL", "C")`, `redirectError` to a file (or read stderr on a second thread), and `waitFor(30, SECONDS)`.

  Resolved: `LC_ALL=C`, stderr redirected to a temporary file, and a 30-second bound that kills git. 8e18324f

- `tools/modules/src/main/scala/io/eitheror/casino/modules/ModuleRecorder.scala:98` — nitpick (non-blocking): a `200` from the device endpoint whose body is not JSON makes `mapper.readTree` throw out of `signIn`, which is a stack trace rather than a refusal. `post` already guards this with `Try`; use the same guard here.

  Resolved: a 200 that is not a JSON object is refused as `Keycloak answered 200 with no JSON: …`. 7ff54c33

- `tools/modules/src/main/scala/io/eitheror/casino/modules/Main.scala:483-494` — nitpick (non-blocking): `validate --all --installation-dir` silently skips a `tenants/<name>/` that has a `modules.lock` but no `values.json` and is not a project under `shared/`. That is the shape of a typo in a tenant's name. A `refused tenants/<name>: neither a brand (no values.json) nor a shared project` line would let the installation's CI catch it.

  Resolved: `refused tenants/<name>: neither a brand (no values.json) nor a shared project`, exit 1; `WhereSuite` case added. ee341be1

- `specs/029-installation-values/handover/gke/README.md:3` — nitpick (non-blocking): it says "ankka-casino" throughout. The repository has been `ankka-modules` since 2026-10-21, and the person moving the files will look for that name.

  Resolved: the prose and the overlay's comments say ankka-modules; the overlay's `?ref` URL keeps `thinkmorestupidless/ankka-casino`, which is still the GitHub repository's name, and the README says so. d09b652e

- `tests/original/players-driver/scenarios.go:129` — nitpick (non-blocking): the reason text still names the mark `TRUST_TEST_ADDRESS`.

  Resolved: the text names the port's mark (it says "the installation's mark is the port's"), not one of the original's variables, so it now reads `TEST_INSTALLATION, spec 029 FR-019`. 34969735

## Questions

- `tools/modules/src/main/scala/io/eitheror/casino/modules/LocalApply.scala:128` — question: the record path assumes `players` has a platform `hostname`. Two places depend on it:
  - "No `players` before core" is decided by `ModuleRecorder.playersAt(cp, project).isLeft`, which is true when `players` runs but is not exposed, or when the control plane gives no hostname.
  - Every record is posted to that `hostname` (`ModuleRecorder.scala:53`).

  On an installation whose control plane reports no hostname (no base domain), core is written before it is recorded even when it is only moved, and every record then fails with `players … has no address`, so no lock apply can complete. Does `ankka local up`, and does the GKE installation, report `hostname` for an exposed service? Running quickstart §3 once would settle it. If either does not, read the address from the brand's own hostnames or the gateway, and decide "players not running" from `cp.services(project)` instead.

  Answered: at ankka v0.18.0 the control plane sets `hostname` on every service read of an exposed service, from its base domain: `controlplane/.../api/ServiceEndpoint.scala:509-527` (`if status.exposed then … hostname = deploy.hostnameFor(…)`), `controlplane/.../deploy/DeployConfig.scala:60-64` (`None` when no base domain), `controlplane/src/main/resources/reference.conf:187-192` (`base-domain = ${?ANKKA_BASE_DOMAIN}`; unset means nothing can be exposed at all, `ExposureRules.scala:25`). GKE: `kustomization/overlays/cloud/kustomization.yaml:313-317` replaces the control plane's `ANKKA_BASE_DOMAIN`, so `players` (core sets `expose: true`) has a hostname. ankka's kind install: `kustomization/deploy-local.sh:47` defaults it to `127.0.0.1.sslip.io`. `ankka local up` (feature 066, `cli/.../local/LocalUp.scala:11-16`) runs the services under docker compose with no control plane, so the tool's `apply` and `status` cannot run against it at all; quickstart §3 now says so. An exposed `players` with no hostname cannot happen at v0.18.0, because exposing needs a base domain. 1d4fefa5

- `contract/schemas/platform.modules.v1.json` — question: `applied` and `moved` are added to `change`'s `enum` in the published v1 schema. `audit` reads any word. Does anything outside this repository (ankka-vendor's agent or its module entity) validate `platform.modules` facts against this schema or switch on `change` exhaustively? If it does, it now meets values it rejects. A line in research.md saying who consumes the topic would settle it.

  Answered: nothing outside this repository reads the topic. ankka-vendor (`main`) only produces it (`src/main/scala/.../cloud/agent/ModuleFacts.scala`, `Topic = "platform.modules"`) and has no consumer of it and no schema check. In this repository only `audit` reads it, decoding `change` as a string (`contract/.../facts/PlatformModules.scala:15-21`) and storing `module.${change}` (`services/audit/.../stored/Stored.scala:144`). Separately, ankka-vendor writes words the v1 enum does not list (`entitled`, `end-delivered`, `applying`, `unfit`, `removing`, `service <s> …`, `failed at <s>`, `ending …`). That mismatch predates this spec: a strict reader would refuse the agent's facts, not `applied` or `moved`. Recorded in research.md. 1d4fefa5

## Praise

- `tools/modules/src/main/scala/io/eitheror/casino/modules/Lock.scala:225-257` — praise: `Lock.check` gathers every refusal in R4's order, makes no call, and names the entry in each line. It asks git for `refs/tags/v<version>`, so a branch named like a release is never read as one. That is the right level of strictness for a file a person edits by hand.
- `tools/modules/src/main/scala/io/eitheror/casino/modules/Settings.scala:43-50` — praise: a restated platform fact is refused naming both the line and where the fact is read (`broker.nodes is reported at GET /installation`), so the operator knows what to delete and where the truth is.
- `tools/modules/src/main/scala/io/eitheror/casino/modules/ModuleRecorder.scala:81-149` — praise: the device grant handles `slow_down`, denial and expiry, and keeps the token in memory with a refresh margin sized for a long apply. The recorder is a trait with an in-memory double that counts control-plane writes before each record. That lets `LocalApplySuite` prove "recorded before its services are written" instead of assuming it.
- `specs/029-installation-values/research.md` — praise: "Found during implementation" and "For spec 033" record each decision taken while building, including the accepted loss of a refused first core record, with who decided it. The next spec can rely on them without rediscovering them.

## Checks applied

- **General checklist, applied:** Correctness; Design and scope; Error handling; Concurrency and state (single-threaded CLI, the `Signed` session's `var` confined to it); Security (new operator route and ACL, device-code client, token handling, no secret in the diff); Data and migrations (a new event-sourced entity in `players` and an additive change to a published topic schema); Tests; Observability (refusal and record lines); API and compatibility (permission matrix, topic enum, the old test mark refused by name); Documentation; Commit hygiene (Conventional Commits, `(029)` scope, trailers present).
- **General checklist, skipped:** Performance (no hot path changed); Dependencies (none added).
- **pr-review-scala, applied:** concurrency and actors (the `players` entity's event handler is pure, and its publisher is a consumer); serialization (the new event and state have named serializers through `PlayersCodecs`); types and totality (the `.get` finding above; `Where.settings.get` on `Directory` is total); error handling (`Try` around git and HTTP; `NonFatal` is not needed where only `IOException` is caught); collections; tests; Scala 3 idioms.
- **pr-review-scala, not reviewed:** the build sets `-deprecation -feature -Wunused:all`, so I did not review those warnings.
- **Project rules read:** `CLAUDE.md` (root and workspace); spec 034's REVIEW.md for the route-naming and caller rules (the new route is an operator ACL, `may("modules.record")`, which that review's rules admit); spec 031's REVIEW.md (the route is not a player route, so `describe-check` is unaffected).
- **Tests run:** with `CASINO_VERSION=0.2.0-029-SNAPSHOT`, `sbt modules/testOnly` of `LockSuite`, `WhereSuite`, `SettingsSuite`, `LockStatusSuite`, `ModuleRecorderSuite`, `LocalApplySuite` and `InstallationFeatures`: 136 passed, 0 failed.
- **Tests not run:** `just test`, `just features`, `just service players test` (needs Docker for the kit) and quickstart §3 (needs a running installation). The author's results for §1 and §2 are in quickstart.md; §3 was not run by the author either.

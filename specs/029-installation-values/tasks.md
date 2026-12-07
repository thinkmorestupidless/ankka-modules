# Tasks: An installation's values live with the installation

**Input**: `specs/029-installation-values/` (spec.md, plan.md, research.md, data-model.md,
contracts/, quickstart.md)

**Tests**: written first for every behaviour, and seen to fail on today's code where today's code
exists; the task says which. Every scenario the spec names is bound (`InstallationFeatures`,
`ManifestFeatures`); an unbound scenario fails its suite.

**Conventions**: publish the contract under `CASINO_VERSION=0.2.0-029-SNAPSHOT` (other worktrees
overwrite the shared snapshot); never run root sbt concurrently with another root sbt; commit through
a private `GIT_INDEX_FILE` when agents run in parallel; no kind locally (`ankka local up` or the
in-memory control plane). `M/` is `tools/modules/src/main/scala/io/eitheror/casino/modules`, `MT/`
its `src/test` twin. Amendments to earlier specs are made in the task that makes them true, as dated
notes ("amended by spec 029, 2026-12-06").

## Format: `[ID] [P?] [Story] Description`

## Phase 1: Setup

- [X] T001 Set `CASINO_VERSION=0.2.0-029-SNAPSHOT` for every `just` run of this branch and note it at the top of `specs/029-installation-values/quickstart.md`; run `just test` and `just features` once to record the baseline counts in `research.md` under *Checks the build makes*
- [X] T002 [P] Check research R3 against git: in a temporary repository with tags `v0.3.0` and `v0.4.0`, `git show v0.3.0:modules/core/module.json` from a process the tool starts, and the failure text for a missing tag; record the command and its failure mapping in `research.md` (*Checks the build makes*)
- [X] T003 [P] Check research R8 against ankka 0.18: read `GET /installation` on `ankka local up` (or ankka's `contracts/control-plane.md` of spec 057 and the 0.18 control plane's source if no installation is up) and record the exact JSON in `research.md`; if `retention` or `broker` differ from 057's contract, stop and ask the person before T021

## Phase 2: Foundational (where things are read from; blocks every story)

- [X] T004 Write `MT/WhereSuite.scala` and `MT/SettingsSuite.scala` first: `Where.from` picks `--installation-dir`, then `CASINO_INSTALLATION_DIR`, then `--installation` as `Local`; refuses a directory beside a local overlay's name and a `--installation` differing from the settings' `INSTALLATION`; resolves settings, values and lock paths per `data-model.md`; lists tenants; `Settings.check` refuses the six overlay lines and `TRUST_TEST_ADDRESS` with their reasons and accepts the rest (the eight facts join it in T025, `PLATFORM_VERSION` in T026, so `dev-kind` and the fixtures keep working until then). They fail to compile until T005
- [X] T005 (FR-016) Implement `M/Where.scala` (R1) and `M/Settings.scala` (R9); `M/Installation.scala` gains `testMarked` (`TEST_INSTALLATION`), `organization` (`ORGANIZATION`) and loading from a `Where`; T004 passes
- [X] T006 Route every brand command in `M/Main.scala` and `M/BrandCommands.scala` (`validate`, `render`, `values push`, `secrets`, `hostnames`, `realm`, `apply`, `status`) through `Where` and run `Settings.check` wherever settings are loaded; `--installation-dir` joins `Main.parse`'s valued flags and the usage text; `status <slug>`'s routing (`Main.scala:48`) asks `Where` whether the tenant exists. Every existing suite passes unchanged on `dev-kind`
- [X] T007 (FR-018) `installation/overlays/dev-kind/settings.env`: remove the six overlay lines (`CLOUD_PROVIDER`, `CLOUD_ACCOUNT`, `CLOUD_LOCATION`, `SECRET_BACKEND`, `OBJECT_STORE`, `OTLP_ENDPOINT`) and rename `TRUST_TEST_ADDRESS=true` to `TEST_INSTALLATION=true`; `tests/fixtures/installations/*` likewise; fix the suites that name them. `just test` passes

## Phase 3: User Story 1 - A real brand is applied from the installation's directory (P1)

**Goal**: settings, values and project come from the installation's directory; this repository keeps
only the local installation and its brands.

**Independent test**: quickstart §2, the `validate`, `render` and no-directory rows.

- [X] T008 [US1] `MT/Fixtures.scala`: `installationDir(settings, tenants)` writes a temporary directory shaped as `data-model.md` from `dev-kind`'s settings and goldvibe's values; `MT/InstallationFeatures.scala` binds `features/brands/installations.feature`'s first four scenarios over the in-memory control plane. Run: they fail
- [X] T009 [US1] (FR-001) `render`, `validate <values>` and `validate --all` read from the directory (FR-005, FR-006): `validate --all --installation-dir` validates every tenant there and the settings; a brand the directory does not hold is refused naming the path looked at; the same brand under two directories renders each directory's values; a `tenants/<slug>/values.json` whose `brand.slug` is not `<slug>` is refused; with a directory, a slug also under `brands/` is read from the directory only. `MT/RenderSuite` gains SC-005's case: `render` naming a directory equals `render` of the same files under `brands/` and `installation/overlays/`
- [X] T010 [US1] The project on a directory installation (FR-021, R12): `Where.project` is the slug in the settings' `ORGANIZATION`; `ORGANIZATION` missing on a directory is refused by `Settings.check`; `--organization` differing is refused; `apply`, `values push`, `secrets`, `hostnames` and `status` use it. Unit cases in `MT/WhereSuite`; the first four scenarios of T008 pass
- [X] T011 [US1] Move `installation/overlays/gke/` out (FR-002, R14): write its `kustomization.yaml`, `cloud-armor.yaml` and `settings.env` less research R9's refused lines plus `ORGANIZATION=` and `TEST_INSTALLATION` absent to `specs/029-installation-values/handover/gke/` with a README saying where it goes in `ankka-deployments`; delete `installation/overlays/gke/`; remove every reference to it (`installation/README.md`, `tools/modules/README.md`, the tool's tests and fixtures, `justfile`). A search for `eitheror-prod`, `europe-west1` and `casino-edge-policy` outside `specs/` finds nothing (SC-004). FR-004's second half (no secret's value in an installation's directory) is held by the values contract, which carries secrets' names only; the tool cannot read a value it is never given, so no check is added
- [X] T012 [US1] FR-003: `installation/README.md` says a component's meaning changes only with a release whose notes say so, and that an installation's overlay names the release it was written against (`?ref=v<version>`); `modules/README.md`'s release steps add the notes line; `handover/gke/kustomization.yaml` names a release
- [X] T013 [US1] Amend spec 001 (FR-007, FR-039, the overlays) and spec 021 (FR-003, `contracts/modules-tool.md`, `contracts/values.md`) where they keep an installation's values here; `brands/README.md` and `installation/README.md` say what stays (goldvibe, guyanabet, `dev-kind`) and what an installation's directory holds

## Phase 4: User Story 2 - A version lock says what a tenant runs (P1)

**Goal**: a lock per tenant; `apply` brings the tenant to it; `status` names every difference; each
module moved is a fact on `platform.modules`.

**Independent test**: quickstart §2's lock rows and §3.

### The lock (FR-007, FR-008, FR-013, FR-019; research R2 to R4, R10)

- [X] T014 [P] [US2] Write `MT/LockSuite.scala` first: the schema (`contracts/lock.schema.json`) refuses extra keys, a brand lock without `core`, a version of another form; `Lock.check` refuses each of `contracts/modules-tool.md`'s lock refusals in R4's order and with no call; a build is admitted only with `TEST_INSTALLATION=true`; a lock on a vendor's installation is refused naming the vendor; the release manifest is read from a tag of a temporary git repository (T002) and rendered as `ReleaseRender.render` renders it; a build reads the working tree and retags its images. Fails to compile until T015
- [X] T015 [US2] Implement `M/Lock.scala` with the schema in `tools/modules/src/main/resources/modules-lock.v1.json` (copied from `contracts/lock.schema.json`), the release manifests from tags (R3) and the range check (R4: `>=`, `>`, `<=`, `<` bounds); T014 passes
- [X] T016 [US2] `render <slug>` and `validate <values>` on a directory read the tenant's lock when present: `--modules`, `--version` and `--channel` beside it are refused; the plan's order and versions are the lock's; `render` prints the `lock …` line and, when a control plane is named, what would change in the project: `LockStatus`'s lines, from the reads `status` makes and no other call (FR-011; T018 first). Bind "a version lock whose versions break a module's dependency range is refused before anything is applied", "a version lock on an installation the vendor serves is refused naming the vendor" and the build outline in `InstallationFeatures`

### Applying and status (FR-008 to FR-011; research R5, R6)

- [X] T017 [US2] (FR-009) `apply <slug>` on a directory requires the lock (a missing lock refused naming its path), applies exactly its modules at its versions through `LocalApply.run`, and before the first write prints a `note … absent from the lock: not removed` line per running module the lock does not name (`M/LocalApply.scala`). Bind "applying a brand brings it to the modules and versions its version lock names" (less its fact step, T022), "changing one brand's version lock moves that brand and leaves another brand untouched" and "a module running in a brand and absent from its version lock is reported and is not removed by applying"
- [X] T018 [US2] (FR-010) New `M/LockStatus.scala` (R6): each running service's image tag from the control plane against the lock; the three line kinds; exit 1 when any. `MT/LockStatusSuite.scala` first (fails until written); `status <slug>` prints them after its existing lines. Bind "a brand running a version its version lock does not name is reported as differing, naming the module and both versions"
- [X] T019 [US2] The shared projects from a lock (FR-007, FR-014, R3, R13): `apply shared/<project>` and `status shared/<project>` with a directory read `<dir>/tenants/<project>/modules.lock`, retag the manifest's images at its version, and resolve `issuerBase` from a `setting:` reference. Bind "a shared project is applied at the version its own version lock names"
- [X] T020 [US2] `shared/{payments,games,programme,reasoner,tools}/manifest.json`: `keycloak.issuerBase`, `KEYCLOAK_URL`, `OPERATOR_CONSOLE_URL`, the programme's three addresses, `SIMULATOR_BRANDS` and `SIMULATOR_EXTERNAL_URL` become `setting:` references (R13); `dev-kind`'s settings and `tests/fixtures/` gain those lines at today's values; `M/Manifest.scala` admits `setting:` in `issuerBase`; `MT/Spec001RenderSuite` and the shared projects' render are unchanged on `dev-kind`. Amend spec 001's shared manifest

### Recording each module moved (FR-012; research R7)

- [X] T021 [US2] `contract/src/main/scala/io/eitheror/casino/contract/access/OperatorPermissions.scala`: `modules.record`, held by `platform_admin` in the role matrix and by no other default role (`contract`'s permission and matrix suites first, failing); `sbt contract/publishLocal` under the branch's version; `just backoffice-contract` copies the permissions into the backoffice page
- [X] T022 [US2] `services/players`: `POST /modules/changes` on `ModulesEndpoint` per `contracts/modules-route.md`, ACL `Routes.operatorMay("modules.record")`, a new `modules/ModuleChanges.scala` publishing `contract.facts.ModuleChange` on `platform.modules` keyed by the module with the operator's subject as the actor. Tests first: the route's unit cases (400s, 401, 403, 202), a kit case that the fact is on the topic with the operator as actor, and `ServiceRouteScanSuite` and `just describe-check players` unchanged (an operator route). `just service players test` passes
- [X] T023 [US2] `brands/_realm` and `M/Realm.scala`: the operators' realm gains the public client `casino-cli`, device-code grant only (research R7), made and brought to by `realm` (`RealmSuite` first). `M/ModuleRecorder.scala`: before the first write, `apply` from a lock signs the person in by device code (address and code printed, token kept in memory only); before writing each module's services it calls the route with that token (core with no `players` running: after core's services are Ready) and prints `recorded <m> applied|moved …`; a failure prints `failed recording <m>: …`, makes the exit 1 and stops the apply there, undoing nothing (decision 2026-12-06, research *Found during implementation*). `MT/LocalApplySuite` cases first (recorded once per module, in order, before its services; core moved recorded before its writes; a refused record stops the apply). Bind the fact step of "applying a brand brings it to the modules and versions its version lock names". Amend spec 021 FR-011 (lock moves recorded through `players`)

## Phase 5: User Story 3 - An installation's facts are stated once (P2)

**Goal**: platform facts only from `GET /installation`, in 057's shape; the casino's conditions from
the settings; one test mark; the platform's version from the control plane only.

**Independent test**: quickstart §2's `BROKER_REPLICAS` row; `ReadinessSuite`; `RuntimesSuite`.

- [X] T024 [US3] `MT/ReadinessSuite.scala` first: `fromControlPlane` reads 057's `broker` and `retention` (`unbounded: true`, `longest: "30d"`) and `erasure` when present (T003's JSON as the fixture); a fact absent is unmet naming the control plane; `settingConditions` names `TEST_INSTALLATION` and refuses a real-money brand on a marked installation before any fact; `fromOverlay` is gone. Run: the retention and test-mark cases fail
- [X] T025 [US3] (FR-015, FR-017) `M/Readiness.scala`: remove `fromOverlay` and its mapping; `fromControlPlane` in 057's shape (R8); `settingConditions` reads `TEST_INSTALLATION` (R10); `M/Values.scala` derives `casino-trust-test-address` from it; `Settings.check` gains the eight facts, and they leave `dev-kind`'s settings and `tests/fixtures/installations/*` (the suites that read them, `ReadinessSuite`, `ManifestSuite`, `ManifestFeatures`, move to the in-memory control plane's `GET /installation`). `validate <values> --real-money` asks the control plane and, unreachable, reports every fact unmet naming it (FR-017); `checked` (shared manifests) likewise. T024 passes
- [X] T026 [US3] `M/Runtimes.scala` (R11, FR-020): the version only from `GET /installation`; `NotAsked` with no control plane, printing the note and refusing nothing; `apply` unchanged; `Settings.check` gains `PLATFORM_VERSION`, which leaves `dev-kind` and the fixtures (the in-memory control plane reports `platformVersion`). `MT/RuntimesSuite` and `PlatformVersionFeatures` cases first. Bind "a brand rendered without asking the installation says whether the installation can run its modules was not checked". Amend spec 031 (`Runtimes.platform`)
- [X] T027 [US3] Bind "a fact the installation reports about itself is read from the installation and never from its settings", "an installation's settings restating a fact the installation reports are refused naming the entry", and in `MT/ManifestFeatures.scala` the changed outline of `features/brands/manifest.feature` (its "that reports it … and the installation as where it was read" wording) and "an installation whose settings enable an unsigned payment provider with no source addresses is refused a brand marked for real money" (its settings wording). Amend spec 034 (FR-012's mark renamed `TEST_INSTALLATION`; the source-address condition's refusal names the settings) and spec 001 (FR-035 to FR-038, FR-040: facts from the control plane only)

## Phase 6: Polish

- [X] T028 [P] `tools/modules/README.md`, `installation/README.md`, `brands/README.md` and `CLAUDE.md` (the working notes on settings, readiness, `TRUST_TEST_ADDRESS`, ankka 057 "in flight", the spec table's 029 row) say what this spec made true
- [X] T029 [P] `specs/033-ephemeral-installation` is on another branch: write, under *For spec 033* in `research.md`, what 033's plan must change now that 029 is built (`TEST_INSTALLATION` exists; builds are admitted in a lock; R13's settings names; `ORGANIZATION` required on a directory); do not edit 033's files
- [X] T030 Run quickstart §1 and §2 end to end and record the results in `quickstart.md`; `just test`, `just features`, `just service players test` and `just backoffice-test` (the permission list) pass; §3 on `ankka local up` when it is up, else say it was not run

### Notes

- **Follow-up (Trevor), after the build**: `specs/029-installation-values/handover/gke/` holds the `gke`
  installation's hostnames and `casino-edge-policy` until a person moves it to `ankka-deployments`. Delete
  the folder in the same change that adds it there (review 2026-12-06); until then it is FR-004's one
  exception (spec.md).

## Dependencies

- Setup → Foundational (T004–T007) → the stories. US1 before US2 (the lock is read through `Where`);
  US3 may run beside US2 after T007.
- T014 → T015 → T016–T020; T021 → T022 → T023; T024 → T025; T003 → T024.
- T011 and T020 both touch `tests/fixtures/` and `installation/README.md`: one after the other.

## Parallel examples

- T002 and T003 beside T001.
- T014 (lock tests) beside T021 (the contract's permission) once T007 is done.
- T024–T026 (US3) beside T017–T020 (US2) once T015 is done; they touch different files but the same
  root build, so their test runs are sequential.

## Implementation strategy

US1 alone is usable: a real brand applied from a directory with versions on the command line. US2
adds the lock and the record; US3 removes the restated facts. Each story's checkpoint is its bound
scenarios passing with `just test`.

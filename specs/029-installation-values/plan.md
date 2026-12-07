# Implementation Plan: An installation's values live with the installation

**Branch**: `029-installation-values` | **Date**: 2026-12-06 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `specs/029-installation-values/spec.md`, reconciled with `main`
after specs 030 to 034 and clarified on 2026-12-06.

## Summary

The modules tool gains a second root, the installation's directory (`--installation-dir`), from which
it reads an installation's settings and each tenant's values and version lock; this repository keeps
the modules, the components, `dev-kind` and its two local brands, and the `gke` overlay leaves. A
version lock (`modules.lock`, JSON) names each module a tenant runs at a release (read from the
release's git tag) or, on an installation marked for tests, a build; `apply` brings a brand to it,
refusing a bad lock before any call; `status` names every difference. Each module applied from a lock
is recorded on `platform.modules` through a new operator route of `players`. Readiness reads every
platform fact from `GET /installation` in ankka 057's shape and the casino's own conditions from the
settings; a settings file restating a platform fact, `PLATFORM_VERSION` among them, is refused. One
test mark, `TEST_INSTALLATION`, replaces `TRUST_TEST_ADDRESS`. Shared manifests read their
installation addresses as settings.

## Technical Context

**Language/Version**: Scala 3 (the root build's `tools/modules` and `contract`; `services/players`),
as every service, on ankka 0.18.0.

**Primary Dependencies**: the tool's existing ones (Jackson, the vendor schema validator, the ankka
control-plane client); git, run as a process for `git show v<version>:…` (R3).

**Storage**: files: `settings.env`, `values.json`, `modules.lock`. `players` stores nothing new; it
publishes on `platform.modules`.

**Testing**: munit and the GherkinSuite in the root build (`just test`), with temporary directories
and a temporary git repository for tags (R15); `players`' unit and kit suites (`just service players
test`); `just features`.

**Target Platform**: the operator's machine or a CI runner, against an ankka control plane; `players`
on ankka.

**Project Type**: a command-line tool and one route of a service.

**Performance Goals**: none beyond today's: `validate` and `render` make no call but those named.

**Constraints**: every refusal before the first call (spec 021); local installations unchanged
(SC-005); nothing committed to `ankka-deployments` from here.

**Scale/Scope**: about twenty commands' paths through `Main`, `BrandCommands`, `Readiness`,
`Runtimes`, `Values`, `Render`; five shared manifests; one route.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Holds | How |
|---|---|---|
| I. The original is the specification | yes | the original has no modules tool, lock or installation directory; nothing is ported, and the spec names its changes as new (no recordings to replay, research R15) |
| II. Money is exact | n/a | no amount moves |
| III. A brand is a project | yes | the project is the brand's slug (R12); the module change route admits the signed-in operator, never a service identity or the tool (R7) |
| IV. Commands over HTTP, facts over topics | yes | the tool's record is an HTTP command to the owner, `players`, which publishes the fact on the brand's topic |
| V. Personal data | n/a | no personal field; the actor is an operator's subject, as the agent's facts carry |
| VI. Scala by default | yes | all Scala |
| VII. The domain's words | yes | the scenarios are in `features/brands/`; `just features` is green (0 findings, 1760 scenarios) |
| Workflow: `just features` before plan | yes | run 2026-12-06 |
| Workflow: recordings named | yes | none, with the reason (R15) |

Re-checked after Phase 1: unchanged.

## Project Structure

### Documentation (this feature)

```text
specs/029-installation-values/
├── spec.md
├── plan.md
├── research.md          R1–R15
├── data-model.md        the directory, settings, Where, Lock, status lines, the fact, readiness facts
├── quickstart.md
├── contracts/
│   ├── modules-tool.md  the argument, the commands, the lines and refusals added
│   ├── modules-route.md players' POST /modules/changes
│   └── lock.schema.json the version lock
├── handover/gke/        written by the tasks: the gke overlay for ankka-deployments
└── tasks.md             /speckit-tasks
```

### Source Code (repository root)

```text
tools/modules/src/main/scala/io/eitheror/casino/modules/
├── Where.scala          new: Local | Directory, the paths, the project (R1, R12)
├── Lock.scala           new: the lock, its schema, its checks, the release manifests from tags (R2–R4)
├── Settings.scala       new: the refused lines (R9)
├── Installation.scala   testMarked, organization; loads from a Where
├── Readiness.scala      fromOverlay removed; fromControlPlane in 057's shape; TEST_INSTALLATION (R8, R10)
├── Runtimes.scala       the control plane only; NotAsked (R11)
├── Values.scala         casino-trust-test-address from TEST_INSTALLATION
├── Main.scala           --installation-dir; every brand command through Where; render/apply/status from the lock
├── BrandCommands.scala  the same; validate --real-money asks the control plane (FR-017)
├── LocalApply.scala     the unlocked note (R5); the record before each module, core on a fresh project after (R7)
├── LockStatus.scala     new: the comparison (R6)
└── ModuleRecorder.scala new: calls players' route as the signed-in operator (R7)
tools/modules/src/main/resources/modules-lock.v1.json   the lock's schema (contracts/lock.schema.json)
tools/modules/src/test/scala/io/eitheror/casino/modules/
├── InstallationFeatures.scala  binds features/brands/installations.feature and manifest.feature's changes
├── WhereSuite.scala, LockSuite.scala, SettingsSuite.scala, LockStatusSuite.scala
└── ReadinessSuite.scala, RuntimesSuite.scala, Fixtures.scala (installationDir, a tagged git repository)
contract/src/main/scala/io/eitheror/casino/contract/access/OperatorPermissions.scala   modules.record
services/players/src/main/scala/io/eitheror/casino/players/api/Endpoints.scala         ModulesEndpoint POST /changes
services/players/src/main/scala/io/eitheror/casino/players/modules/ModuleChanges.scala  new: publishes the fact
services/players/src/test/scala/…                                                      route and fact suites
shared/{payments,games,programme,reasoner,tools}/manifest.json   setting: references (R13)
installation/overlays/dev-kind/settings.env   refused lines out; TEST_INSTALLATION=true for TRUST_TEST_ADDRESS; R13's lines in
installation/overlays/gke/                    deleted (R14), its content to specs/029-installation-values/handover/gke/
specs/001-…, specs/021-…, specs/031-…, specs/034-…   amended in place, each "amended by spec 029"
CLAUDE.md, brands/README.md, installation/README.md, tools/modules/README.md
```

**Structure Decision**: the work is in the root build's tool, with one route in `players` and the
contract's permission; no new sbt build and no new service.

## Order of work

1. `Where`, `Settings`, the test mark and `Installation` (R1, R9, R10): every command still behaves
   as today on `dev-kind`, whose settings lose the refused lines.
2. Readiness from the control plane in 057's shape; `Runtimes` without the settings (R8, R11).
3. The lock: schema, checks, release manifests from tags, builds (R2–R4).
4. `render`, `apply`, `status`, `validate --all` from a directory and a lock (R5, R6, R12).
5. `players`' route and the permission; the tool's recorder (R7).
6. The shared manifests' settings (R13); `gke` out and its handover (R14).
7. The bound features; the amendments to specs 001, 021, 031 and 034; the READMEs and CLAUDE.md.

## Complexity Tracking

None: no principle is violated.

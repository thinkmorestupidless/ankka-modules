# Research: An installation's values live with the installation

Read on 2026-12-06 from `main` at `5e8330f8` (spec 034 merged), the modules tool under
`tools/modules/`, the shared manifests under `shared/`, the overlays under `installation/`, spec 033's
design (branch `033-ephemeral-installation`) and ankka spec 057 (merged as ankka #127, released in
v0.14.0).

## Findings that shape the plan

- **The tool resolves everything under one root.** `Main.root()` is `CASINO_ROOT`, else the working
  directory; `Installation.load(root, name)` reads `installation/overlays/<name>/settings.env`;
  `Main.values` reads `brands/<slug>/values.json`; `brandSlugs` lists `brands/`; `status <slug>` is
  routed to the brand form only when `brands/<slug>/values.json` exists (`Main.scala:48`).
- **No release has been tagged.** `git tag` holds no `v*`. Every module manifest names its images at
  `:0.0.0` and `ReleaseRender.render` retags them at a release; the shared manifests name theirs at
  `:0.1.0`. A lock naming a release therefore names a version the first `v*` tag will create; until
  then only spec 033's test builds can be applied from a lock.
- **Versions come from the command line.** `Main.versions` reads `--version m=v,…` or the vendor's
  channel; `BrandRender.plan` takes the map. The manifests are always the checkout's.
- **Dependency ranges exist.** `modules/casino/module.json` declares
  `"dependencies": [{"module": "core", "range": ">=0.3.0 <1.0.0"}]`; `BrandRender.ordered` orders by
  them but no command checks a version against a range.
- **Readiness reads ankka's old field names.** `Readiness.fromControlPlane` reads `erasure`,
  `broker` and `topics.longestRetention`. ankka 057's contract (`contracts/control-plane.md`) reports
  `broker: {nodes, defaultCopies, minInSync}`, `retention: {longest, unbounded}` and leaves
  `erasure` absent until ankka spec 042. So today a 0.18 control plane's retention is read as not
  stated. `validate <values>` maps the overlay instead and makes no call (`Main.scala:93`).
- **Spec 034's conditions are settings.** `Readiness.settingConditions` reads `GIGADAT_BASE_URL`,
  `GIGADAT_WEBHOOK_SOURCE_IPS` and `TRUST_TEST_ADDRESS`; `Values.derived` writes the key
  `casino-trust-test-address` from `TRUST_TEST_ADDRESS` (`Values.scala:82`), which `players` reads.
- **The platform's version falls back to the settings.** `Runtimes.platform` reads
  `GET /installation`'s `platformVersion`, else `PLATFORM_VERSION`.
- **The tenant project.** `Values.tenantProject(slug, organization)` is the slug, or
  `<organization>-vendor` when `--organization` is given; `apply` takes the organisation from
  `--organization`, `ANKKA_ORGANIZATION`, else `eitheror`.
- **Only the vendor's agent publishes `platform.modules`.** `contract.facts.PlatformModules` is the
  topic; nothing in this repository produces to it; `audit` consumes it.
- **`players` already serves the modules page** (`ModulesEndpoint`, `/v1/casino/brands/<slug>/modules`,
  `modules.read` and `modules.request`, through the vendor's agent).
- **The shared manifests carry the local installation.** Each has `keycloak.issuerBase` and some
  `KEYCLOAK_URL` at `https://auth-casino.127.0.0.1.sslip.io:8443`; `payments` has
  `OPERATOR_CONSOLE_URL`; `programme` has `AFFILIATE_PORTAL_BASE_URL`,
  `AFFILIATE_BACKOFFICE_BASE_URL` and `PUBLIC_URL`; `tools` has `SIMULATOR_BRANDS` and
  `SIMULATOR_EXTERNAL_URL`. Payment providers' addresses are already `setting:` references.
- **Two local brands, not one.** `brands/guyanabet` is spec 027's reference-site brand on `dev-kind`
  (`brands/README.md`), used by `local/guyanabet/` and the SDK's suites; it takes no real money.
- **`installation/overlays/gke`** holds `kustomization.yaml`, `settings.env` (eitheror's production
  project, addresses and every platform fact) and `cloud-armor.yaml`.

## R1. Where an installation is: local, or a directory

**Decision**: One type, `Where`, replaces the two path computations: `Local(root, name)` resolves
as today (`installation/overlays/<name>/settings.env`, `brands/<slug>/values.json`, no lock);
`Directory(dir)` resolves `<dir>/casino/settings.env`, `<dir>/tenants/<name>/values.json` and
`<dir>/tenants/<name>/modules.lock`. It is chosen once per command from `--installation-dir` or
`CASINO_INSTALLATION_DIR`; `--installation <name>` beside it must equal the settings' `INSTALLATION`,
and `--installation dev-kind` (or any name with an overlay here) beside a directory is refused (spec
edge case). Manifests, shared manifests, schemas, the contract and the realm templates stay
`root`'s.

**Rationale**: every command that names a brand needs the same three paths; one resolver keeps
`validate`, `render`, `values push`, `secrets`, `hostnames`, `realm`, `apply` and `status` from each
growing its own (FR-006).

**Alternatives rejected**: a second `CASINO_ROOT` (it would move the manifests too); copying the
directory into `brands/` (two copies of one fact).

## R2. The version lock's shape

**Decision**: `modules.lock` is JSON, validated by a schema in the tool's resources:

```json
{ "modules": { "core": "0.3.0", "casino": "0.3.0", "engagement": "0.3.0" } }
```

for a brand, and `{ "version": "0.3.0" }` for a shared project. A version is a release
(`<major>.<minor>.<patch>`, as `ReleaseRender.version`) or, on a test installation only, a build
`0.0.0-t<run id>-<attempt>` (FR-019). Nothing else is allowed in the file.

**Rationale**: "a small JSON file written by a person" (spec Assumptions); one key per module is the
smallest statement FR-007 needs and diffs one line per upgrade (SC-003).

**Alternatives rejected**: the vendor's entitlement shape (it carries channels and pins this
installation does not have); a `.env` (no nesting for the shared form, and no schema).

## R3. The manifest at a locked version is the release's

**Decision**: For a released version, the tool reads `modules/<m>/module.json` at the git tag
`v<version>` of `root` (`git show v<version>:modules/<m>/module.json`) and renders it with
`ReleaseRender.render(m, version)`: images at the version, topic contracts inlined, as the release
published it. A missing tag is "not a release" (FR-008). A build version on a test installation
reads the working tree's manifest and retags its images at the build. A shared project's
manifest is always the working tree's, with its services' images retagged at the lock's version.

**Rationale**: decision 0055 releases every module from one tag, so the tag holds exactly what was
released; reading it keeps a lock independent of which commit the person has checked out. The
contract schemas inlined are the checkout's: a topic's `v1` contract only grows compatibly
(constitution IV), so a newer checkout's schema admits an older release's facts.

**Alternatives rejected**: requiring the checkout to be at the lock's tag (a brand at 0.3.0 and one
at 0.4.0 could not be checked from one checkout); fetching the published render from the vendor
(no vendor serves these installations).

## R4. A lock is checked before any call

**Decision**: `Lock.check(lock, manifests)` refuses, in this order and with no call: a module no
manifest describes; a version that is not a release (or a build off a test installation); `core`
absent; a module whose dependency is absent; a version outside a dependency's `range` (a range is
read as space-separated `>=`, `>`, `<=`, `<` bounds of semver versions, the only form the manifests
use); and `--modules`, `--version` or `--channel` beside a lock (FR-008).

## R5. Applying from a lock, and what it does not remove

**Decision**: `apply <slug>` on a directory installation reads the lock, passes the modules it names
as the order and their versions to `BrandRender.plan` and `LocalApply.run` unchanged. Before the
first write it lists the project's running services that no locked module owns and prints each as
`note module <m> is running and absent from the lock: not removed` (FR-009). Removing a module stays
spec 021 FR-001's act.

## R6. Status compares with the lock

**Decision**: `status <slug>` with a lock reads each running service's image from the control plane
(`GET /services/{project}`), takes its tag as the module's running version, and reports per module:
`differs <m>: running <a>, locked <b>`, `missing <m>: locked <b>, not running`, `unlocked <m>:
running <a>`. It exits 1 when there is any (FR-010). The status line names the lock's path.

## R7. Each module moved from a lock is a fact on `platform.modules`

**Decision** (clarification 2026-12-06, the person's choice among three): `players` gains
`POST /v1/casino/brands/<slug>/modules/changes`, on its `ModulesEndpoint`, admitting an operator
holding a new permission `modules.record` (held by `platform_admin` in the role matrix). Its body is
one module change in `contract.facts.ModuleChange`'s fields less the time (module, change, version,
channel absent, actor); `players` publishes it on the brand's `platform.modules` keyed by the
module, as the agent's are, and answers `202`. `apply` calls it once per module applied or moved,
before writing any of the module's services (core with no `players` running: after core's services
are Ready); a failure to record is reported (`failed recording <m>`), makes the exit 1 and stops the
apply there, undoing nothing already written (decision 2026-12-06, *Found during implementation*).

The tool's operator token (decision 2026-12-06, from analyze): the realm step adds a public client
`casino-cli` to the operators' realm, admitting only the device-code grant. Before its first write,
`apply` from a lock signs the person in with the device code (it prints the address and the code,
and waits) and keeps the token in memory for the run; nothing is written to disk. The token is the
person's own sign-in, so the route admits the person (constitution III).

Before the sign-in (review, 2026-12-06): the realm step runs after the modules, so on an installation
whose operators' realm predates `casino-cli`, or has no operators' realm, nothing had made the client
before the device code was asked for. `apply` from a lock that changes something now makes the operators'
realm and `casino-cli` first, with the calls the realm step makes for them (`Realm.ensureOperators`), when
a Keycloak administrator is available; without one, a realm lacking the client (Keycloak answers the
device code `401 invalid_client`, or `404 Realm does not exist`; any other `404` is refused with its
status and body, naming the address asked) is refused before any write: `refused the operator's sign-in:
the operators' realm has no casino-cli client; run realm <slug> first (it needs
CASINO_KEYCLOAK_ADMIN_USERNAME and CASINO_KEYCLOAK_ADMIN_PASSWORD)`. A realm `apply` has just made is
followed by a `note` that the person signing in must already be a `platform_admin` in it. A lock that
changes nothing signs no one in. The person who signs in holds `platform_admin` in `eitheror`. No step of
the tool creates them: the realm file holds no user and the backoffice invites only for a signed-in
operator, so on a new installation the Keycloak administrator makes the first one, once the realm exists
(`local/guyanabet/operator-token.sh` does it locally). On a brand's first apply, core is applied and then
recorded once its services are Ready, as decided above.

**Rationale**: reporting and the shared audit read lock moves exactly as they read the agent's
(spec 021 FR-011); the operator's own sign-in admits the person, not the tool (constitution III).

**Alternatives rejected** (by the person): the lock's git history and the control plane's history
alone (audit would not see lock moves); the tool as a registered machine producing to the topic (a
machine and token per brand, and the broker exposed outside the cluster).

## R8. Readiness: platform facts from the control plane, the casino's from the settings

**Decision**: `Readiness.fromOverlay` is removed with its mapping (FR-015). `fromControlPlane` reads
057's fields: `broker.nodes`, `broker.defaultCopies`, `broker.minInSync`; `retention.unbounded: true`
as `topics.longestRetention = unbounded`, else `retention.longest` as its duration; `erasure`
(`enabled`, `keyringInstances`) when present. The vendor's names in the core's `requires[]` are
unchanged. `validate <values> --real-money` asks the control plane (`HttpControlPlane.fromEnvironment`)
and, when it cannot reach it, reports every fact unmet naming the control plane (FR-017). The
casino's conditions (`settingConditions`: the source addresses and the test mark) are read from
the settings and name the settings file. `EDGE_PROTECTION` stays a setting the tool reads nowhere
today (spec 001 FR-034 is met by the installation's overlay, not checked by the tool); this spec
adds no check for it.

**Consequence**: ~~until ankka 042 reports erasure, every real-money check is refused naming FR-036
the erasure of personal data, as the vendor's agent already refuses it (CLAUDE.md).~~ Corrected
2026-12-06 (T003): ankka 042 is in 0.18.0, which reports `erasure: {enabled, keyringInstances}`, so an
installation with erasure on meets FR-036 from its control plane; nothing is refused for erasure alone.

## R9. The installation's settings: what is refused

**Decision**: `Settings.check` refuses, with the line and where the fact is stated: the eight
facts FR-015 names (`BACKUP_POINT_IN_TIME`, `BACKUP_OFF_CLUSTER_COPY_REQUIRED`, `ERASURE_ENABLED`,
`ERASURE_KEYRING_REPLICAS`, `BROKER_REPLICAS`, `TOPIC_COPIES`, `BROKER_MIN_IN_SYNC`,
`TOPIC_LONGEST_RETENTION`) and `PLATFORM_VERSION` as "reported at `GET /installation`"; the six
overlay lines (`CLOUD_PROVIDER`, `CLOUD_ACCOUNT`, `CLOUD_LOCATION`, `SECRET_BACKEND`,
`OBJECT_STORE`, `OTLP_ENDPOINT`) as "the platform's own overlay"; and `TRUST_TEST_ADDRESS` as
"renamed `TEST_INSTALLATION` (spec 029 FR-019)". Every other line is accepted: the payment
providers' addresses are many and grow, and an unknown line is read by nothing. Every command that
loads settings runs the check first (so `dev-kind`'s file is held to it, FR-018).

## R10. One test mark

**Decision**: `TEST_INSTALLATION=true` replaces `TRUST_TEST_ADDRESS` (clarification 2026-12-06). The
tool's `Installation.testMarked` reads it; `Readiness.settingConditions` names it; `Values.derived`
writes the key `casino-trust-test-address` from it (the key's name and what `players` does with it
are unchanged, so no service changes); `dev-kind`'s settings carry it. A lock's build version
(`0.0.0-t<digits>-<digits>`) is admitted only when it is set. A real-money brand on a marked
installation is refused before any fact is read.

## R11. The platform's version only from the control plane

**Decision**: `Runtimes.platform(cp)` reads only `GET /installation`. With no control plane asked
(`render`, `validate`) it answers `NotAsked`, and the check prints `note the runtimes were not
checked: no control plane was asked` and refuses nothing; `apply` always asks and refuses as spec
031 does when the version is not reported. `PLATFORM_VERSION` leaves `dev-kind` and is refused by
R9.

## R12. The organisation and the project

**Decision**: On a directory installation with no vendor, the project is the brand's slug (or the
shared project's name) in the organisation the settings name (`ORGANIZATION`, required there);
`--organization` beside it must equal it. `Values.tenantProject` keeps its vendor form; a new
`Where.project(slug)` gives the directory form. Local installations behave as today.

## R13. The shared manifests read the installation's settings

**Decision**: In `shared/<project>/manifest.json`, `keycloak.issuerBase`, every `KEYCLOAK_URL`,
`OPERATOR_CONSOLE_URL`, the programme's three addresses, `SIMULATOR_BRANDS` and
`SIMULATOR_EXTERNAL_URL` become `setting:` references (`KEYCLOAK_ISSUER_BASE`,
`PAYMENTS_OPERATOR_CONSOLE_URL`, `AFFILIATE_PORTAL_BASE_URL`, `AFFILIATE_BACKOFFICE_BASE_URL`,
`PROGRAMME_PUBLIC_URL`, `SIMULATOR_BRANDS`, `SIMULATOR_EXTERNAL_URL`), and `issuerBase` accepts a
`setting:` reference as the services' environment does. `dev-kind`'s settings gain those lines at
today's local values, so `render` of a shared project on `dev-kind` is unchanged (SC-005). The
images' `:0.1.0` is replaced by the lock's version on a directory installation (R3).

## R14. What leaves and what stays

**Decision**: `installation/overlays/gke` leaves this repository, with `cloud-armor.yaml`
(clarification 2026-12-06). Its contents are written, minus the lines R9 refuses, to
`specs/029-installation-values/handover/gke/` for the person to add to the installation's directory
in `ankka-deployments`, and deleted from `installation/overlays/`; nothing is committed to
`ankka-deployments` from here. `brands/goldvibe` (the example) and `brands/guyanabet` (spec 027's
local reference-site brand) stay: both run only on `dev-kind`, take no real money, and name only
local addresses, which is what FR-002 keeps (its "one example brand" was written before spec 027
merged; FR-002 is reworded to "the local installation's brands"). `installation/base` stays as the
component every overlay composes.

## R15. Tests

**Decision**: The tool's suites run with a temporary directory shaped as an installation's
(`Fixtures.installationDir`), built from `dev-kind`'s settings and goldvibe's values, and a git
repository in a temporary directory with a `v0.3.0` and a `v0.4.0` tag for R3. The scenarios of
`features/brands/installations.feature` and the changed ones of `manifest.feature` are bound in a new
`InstallationFeatures` over the in-memory control plane. `players`' route is held by a unit test of
the endpoint, a kit test that the fact reaches `platform.modules`, and `ServiceRouteScanSuite`
(an operator ACL).

**Recordings**: none. The original has no modules tool, no lock and no installation directory;
nothing here is ported, so no ankka-port recording is replayed and no parity test is added
(constitution workflow).

## Found during planning

- ankka 057 is released (v0.14.0), not in flight as the spec's Assumptions and this repository's
  CLAUDE.md said; the spec's Assumptions are corrected.
- `brands/guyanabet` stays (R14); FR-002 is reworded.

## Checks the build makes

### The baseline (T001, 2026-12-06, at `87b74a1e`)

Every `just` and `sbt` run of this branch exports `CASINO_VERSION=0.2.0-029-SNAPSHOT` (other worktrees
publish `0.2.0-SNAPSHOT` over each other). Before any change:

- `just features`: 0 findings in 1760 scenarios and 31 specs.
- `just test`: the contract's build 360 passed, 17 ignored; the second build 36 passed; the modules tool
  226, 223 passed, 27 ignored, **3 failed**, all in `ManifestFeatures`: the two rows of the changed
  outline "a brand marked for real money is refused on an installation that is not fit for it" (its
  "that reports it …" steps) and "an installation whose settings enable an unsigned payment provider
  with no source addresses is refused a brand marked for real money". These are this spec's changed
  scenarios of `features/brands/manifest.feature`, unbound until T027. Because sbt fails, `just test`
  stops before its last two steps; run alone, `scripts/describe-diff.test.sh` is ok and `go test ./...`
  in `tests/` passes (8 packages). `features/brands/installations.feature` is named by no suite yet, so
  its scenarios do not fail until `InstallationFeatures` binds it (T008).

### A release's manifest from its tag (T002, research R3)

In a temporary repository with tags `v0.3.0` and `v0.4.0` (different `modules/core/module.json` at
each), run from a JVM process (`ProcessBuilder`, as the tool will) and from the shell, git 2.54:

```text
git -C <root> show refs/tags/v0.3.0:modules/core/module.json   exit 0, the file at v0.3.0
git -C <root> show refs/tags/v0.4.0:modules/core/module.json   exit 0, the file at v0.4.0
git -C <root> show refs/tags/v0.5.0:modules/core/module.json   exit 128, stderr "fatal: invalid object name 'refs/tags/v0.5.0'."
git -C <root> show refs/tags/v0.3.0:modules/nope/module.json   exit 128, stderr "fatal: path 'modules/nope/module.json' does not exist in 'refs/tags/v0.3.0'"
```

The tool names the tag as `refs/tags/v<version>`, not `v<version>`, so a branch of that name is never
read as a release. The mapping: exit 0 → the manifest; `invalid object name` → `'<v>' is not a release
(no tag v<v>)`; `does not exist in` → the module is not in that release, refused as `no manifest
describes module '<m>'` at that version; any other non-zero exit → refused with git's stderr. The
command is run with `-C <root>`, so it needs no working directory of its own.

### `GET /installation` at ankka 0.18.0 (T003, research R8)

No installation was started. Read from ankka at tag `v0.18.0` (read only):
`controlplane/src/main/scala/.../api/InstallationEndpoint.scala` (what is reported),
`controlplane-api/src/main/scala/.../api/descriptors.scala` (`Installation`, `InstallationBroker`,
`InstallationRetention`, `InstallationErasure`), `.../api/backups.scala` (`InstallationStatus`),
`docs/reference/control-plane-api.md` (the wire, "absent rather than guessed": `None` and defaults are
left out) and `specs/057-tenancy-and-replication-seams/contracts/control-plane.md`. The reply, the
fields readiness reads:

```json
{
  "platformVersion": "0.18.0",
  "backups": { "backupTarget": "object-store", "retentionDays": 30, "copyRequired": true,
               "sharesFailureDomain": false, "encryption": "…" },
  "broker": { "nodes": 3, "defaultCopies": 3, "minInSync": 2 },
  "retention": { "unbounded": true },
  "erasure": { "enabled": true, "keyringInstances": 2 }
}
```

- `broker`: always present; `nodes` absent when `ANKKA_BROKER_NODES` is unset ("not stated");
  `defaultCopies` and `minInSync` always present. As 057's contract.
- `retention`: always present; `{ "unbounded": true }` with `longest` absent, or `{ "longest": "30d" }`
  with `unbounded` absent (its default, `false`, is not written). 057's example writes
  `"longest": null`; the meaning is the same and R8's reading (`unbounded: true` → `unbounded`, else
  `longest`) holds for both. No difference that stops T021.
- `erasure`: **differs from R8 and 057**. ankka 042 is in 0.18.0 (its T025): the endpoint always
  reports `erasure: {enabled, keyringInstances}` from `ANKKA_ERASURE` (`on`/`off`, default off) and
  `ANKKA_KEYRING_INSTANCES` (default 2), "never left unstated". So erasure is a reported fact at 0.18,
  and R8's consequence ("every real-money check is refused naming FR-036 until ankka 042") no longer
  holds: an installation with `ANKKA_ERASURE=on` meets FR-036 from the control plane. `fromControlPlane`
  already reads `erasure.enabled` and `erasure.keyringInstances`, so the code needs no change for it;
  CLAUDE.md's "`erasure` stays not stated until ankka spec 042" is out of date (T028).
- `platformVersion`: always present.

## Found during implementation

- **SC-004 and the release registry** (2026-12-06, T011): `europe-west1-docker.pkg.dev/eitheror/casino`
  stays in the module manifests, `release.yml` and `local/`. It is where a release's images are
  published, the same for every installation, not an installation's account, address or hostname,
  so SC-004's search excludes it. Making the registry a setting is not this spec's.
- **Erasure is reported at ankka 0.18.0** (T003): ankka 042 is in 0.18.0, so `GET /installation`
  reports `erasure: {enabled, keyringInstances}`. R8's consequence (every real-money check refused
  until 042) no longer holds; corrected in R8 and in `CLAUDE.md` (T028).
- **The change words on `platform.modules`** (2026-12-06, T022): `data-model.md` says nothing in the
  contract changes, but `ModuleChange.Changes`, which the topic's published schema gives as the enum of
  `change`, held only the agent's six words. `applied` and `moved` are added to it, and `players` to the
  topic's producers, so a lock's record conforms to the schema; `audit` reads any word (`module.<change>`).
- **`players` publishes through an entity** (2026-12-06, T022): in ankka only a consumer produces to a
  topic, so the route persists each change as an event of `ModuleRecords` (keyed by the module) and
  `ModuleChangesPublisher` publishes it, `ce-id` `module/<m>/<seq>`. The plan's "stores nothing new"
  holds only for state: the journal keeps the history the topic repeats.
- **What is recorded** (2026-12-06, T023): a module the lock changes, read from the services running
  before the apply: `applied` when none of its services ran, `moved` from the version they ran. A module
  already at its locked version is not recorded, so a second apply records nothing; a record that
  failed is therefore not retried by applying again (the module is already at its version).
- **Who reads `platform.modules`** (review, 2026-12-06): in this repository only `audit`, which decodes
  `change` as any string and stores `module.<change>` (`services/audit/.../stored/Stored.scala:144`); no
  reader validates a fact against `platform.modules.v1.json`. ankka-vendor (`main`) only produces the
  topic (`cloud/agent/ModuleFacts.scala`) and reads none of it, so adding `applied` and `moved` to the
  schema's `change` enum breaks no reader. Its own words (`entitled`, `end-delivered`, `applying`,
  `unfit`, `removing`, `service <s> …`, `failed at <s>`, `ending …`) are mostly not in the enum: the
  enum describes the agent's words as spec 021 recorded them, not as ankka-vendor now writes them; a
  reader that validated against it would refuse the agent's facts, not these two.
- **The device sign-in's lifetime** (2026-12-06, T023): an apply waits on services for minutes, longer
  than an access token lives, so the session refreshes the token with its refresh token, in memory,
  when it is within 30 seconds of lapsing.
- **`modules.record` and a brand's own roles** (2026-12-06, T021): no default role carries it. The backoffice
  lists it under configuration, as every permission of the contract, but `players` refuses putting a
  permission into a role to an operator who does not hold it (`giver_lacks`), so only `platform_admin` can
  put it in a brand's role; `brand_admin`'s bag is every permission less this one.
- **Ranges and builds** (2026-12-06, T015; Trevor confirmed): a dependency locked at a build
  (`0.0.0-t<run>-<attempt>`) is not compared with a range. A build carries the working tree's manifests,
  whose ranges name releases a build is not; the test installation that runs it is where it is checked.
- **The retention notes read the control plane** (2026-12-06, T025): the topics' `retention below intent`
  notes read `TOPIC_LONGEST_RETENTION`, which leaves the settings. They now read the retention
  `GET /installation` reports (`Installation.reported`, set by `apply` and `status` once they ask the
  control plane); `render` and `validate`, which ask none, print no such note.
- **The test mark's condition** (2026-12-06, T025, T027): the condition is named `the test installation`
  and its refusal is `real-money: FR-040 the test installation: TEST_INSTALLATION=true (from <settings>)`,
  as `contracts/modules-tool.md` words it. `features/brands/manifest.feature`'s "it is refused, naming the
  test address" is bound to that refusal: the mark is what makes the installation believe a test address.
- **`validate` makes one call for real money** (2026-12-06, T025): a real-money check asks
  `GET /installation` and prints `calls: 1`; on an installation marked for tests it is refused first and
  prints `calls: 0`. A brand not taking real money is validated with no call, its casino conditions from the
  settings and a note that the platform's facts were not read.
- **The in-memory control plane reports a platform** (2026-12-06, T026): `InMemoryControlPlane` answers
  `GET /installation` with `{"platformVersion":"0.18.0"}` by default, so the suites that apply need no
  fixture root; `Fixtures.applyRoot` and `withPlatform` are gone.

## For spec 033

Spec 033 (`specs/033-ephemeral-installation`, branch `033-ephemeral-installation`) was designed before
029 was built and on the assumption that 029 admits only releases. What its plan must change now that 029
is built (written 2026-12-06, T029; 033's files are not edited from here):

- **`TEST_INSTALLATION` exists.** 029 FR-019 made it the one test mark (replacing `TRUST_TEST_ADDRESS`,
  which `validate` now refuses) and lists it among the casino's settings (FR-016). 033's R9 and
  `contracts/modules-tool.md` "Test installations" add nothing for it; `Installation.testMarked` is
  built. 033 still owns refusing `TEST_INSTALLATION=true` beside `VENDOR_URL` (its contract), which 029
  does not check: a lock on a vendor's installation is refused, but the settings line pair is not.
- **Builds are admitted in a lock.** `0.0.0-t<run>-<attempt>` (both parts digits) is accepted in a brand's
  and a shared project's lock only where the settings say `TEST_INSTALLATION=true`, reading the working
  tree's manifests and retagging their images at the build (R3); elsewhere it is refused as
  `modules.<m>: '<v>' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds`,
  not 033's `not a release`. A dependency locked at a build is not compared with a range. 033's plan line
  "`Lock.scala` 0.0.0-t<run> on a test installation" is done; `--image-repository` is not, and stays 033's.
- **R13's settings names.** The shared manifests read `KEYCLOAK_ISSUER_BASE` (their `keycloak.issuerBase`
  and every `KEYCLOAK_URL`), `PAYMENTS_OPERATOR_CONSOLE_URL`, `AFFILIATE_PORTAL_BASE_URL`,
  `AFFILIATE_BACKOFFICE_BASE_URL`, `PROGRAMME_PUBLIC_URL`, `SIMULATOR_BRANDS` and `SIMULATOR_EXTERNAL_URL`
  as `setting:` references. 033's R10 ("033 does this where 029 has not") is done; its `settings.env`
  template must carry these seven lines with `{{BASE}}`, and `SIMULATOR_BRANDS` its brands' list (033
  adds guyanabet there, not in the manifest).
- **`ORGANIZATION` is required on a directory.** `Settings.check` refuses settings in an installation's
  directory without it, and every project (a brand's slug, a shared project's name) is made in it;
  `--organization` beside it must be equal. 033's template must state it (its project root's organisation).
- **The settings state no platform fact.** The eight readiness facts and `PLATFORM_VERSION` are refused
  in any settings file; readiness and the runtime check read `GET /installation` only. 033's R7 already
  says so; its test installation's control plane must report `platformVersion` (ankka 0.18.0 does), or
  every apply is refused.
- **Applying from a lock signs a person in and records each module.** Before its first write, `apply`
  from a lock signs the person in by device code through the operators' realm's client `casino-cli` and,
  per module moved, posts to players' `modules/changes` with that token (R7); a refused record fails the
  apply's exit. A CI run has no person to complete a device sign-in, so 033's `brands.sh` cannot apply
  from a lock as built. 033 must decide how a run is signed in (for example a test operator signed in
  with a grant only a test installation's realm admits) or whether a run's records are made at all;
  029 offers no switch to skip them.
- **Readiness on a test installation.** A real-money brand is refused there by the mark before any fact
  is read (FR-019), so 033's "fails on facts as well as on R9's guard" holds only for the mark: no call
  is made.
- **A module is recorded before it is applied** (Trevor, 2026-12-06): `apply` from a lock records
  `applied` or `moved` for a module before writing any of its services; a failed record stops
  `apply` with nothing of that module changed. Recording after Ready lost the record for good when
  it failed, since a second `apply` finds nothing to change. Audit may therefore hold a record for a
  module whose services did not come up; `status` shows that difference.
  The exception (Trevor, 2026-12-06): `players` is core's, so when core is applied with no `players`
  running (a brand's first apply), core's record is made after its services are Ready; a failure
  there exits 1 with core kept, and nothing after it runs. A failed record stops everything after
  it, hostnames and the realm included; the next `apply` retries every module not written, since the
  lock still differs. A refused first record of core is not retried (core already runs at its locked
  version, so nothing differs): that one record is lost, accepted with the exception, and the
  `failed recording core` line is the operator's prompt to record it by hand.

## Design finished

2026-12-06: analyze reported nothing above LOW (second round). The first round's findings: one HIGH
(how the tool gets an operator token for R7; decided: device sign-in through `casino-cli`), three
MEDIUM applied (FR-003 had no task; FR-011's "what would change" had no task; the settings' refused
lines were removed before the code that stops reading them), and LOW edge cases folded into tasks.

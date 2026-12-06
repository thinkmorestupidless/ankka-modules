# Data model: An installation's values live with the installation

Files, and the tool's types that read them. No service stores anything new; `players` publishes one
more kind of fact it did not publish before (R7).

## The installation's directory (FR-001)

```text
<dir>/
├── casino/
│   ├── kustomization.yaml     the installation's overlay over this repository's components, at a release
│   └── settings.env           the installation's settings (below)
└── tenants/
    ├── <slug>/                one per brand on the installation
    │   ├── values.json        spec 021's values contract, unchanged in shape
    │   └── modules.lock       the brand's version lock
    └── <shared project>/      payments, games, programme, reasoner, tools
        └── modules.lock       the shared project's version lock
```

Rules: `values.json`'s `brand.slug` equals the directory's name; a tenant with values and no lock
can be validated and rendered with versions on the command line and cannot be applied; no file holds
a secret's value (FR-004).

## The installation's settings (`settings.env`, FR-016)

`KEY=value` lines, `#` comments. Kinds of line:

| Kind | Lines | Rule |
|---|---|---|
| identity | `INSTALLATION`, `ORGANIZATION` (directory installations, FR-021), `VENDOR_URL` | `INSTALLATION` required; equals `--installation` when given |
| sign-in | `KEYCLOAK_HOSTNAME`, `KEYCLOAK_ISSUER_BASE`, `KEYCLOAK_JWKS_BASE` | |
| addresses | `PLAYER_SITE_BASE`, `PSP_GATEWAY_PUBLIC_URL`, `INGEST_URL`, `GAMES_PROVIDER_URL`, `GAMES_REPORTING_ZONE`, each payment provider's `*_URL`, R13's seven | |
| casino conditions | `GIGADAT_WEBHOOK_SOURCE_IPS`, `EDGE_PROTECTION`, `TEST_INSTALLATION` | read by readiness (R8, R10) |
| refused | R9's fifteen and `TRUST_TEST_ADDRESS` | `validate` refuses naming the line and where the fact is stated |

Type: `Installation(name, settings, source)` gains `testMarked: Boolean` and `organization:
Option[String]`; `Settings.check(installation): Vector[Refusal]` (R9).

## Where (R1)

```scala
enum Where:
  case Local(root: Path, name: String)   // installation/overlays/<name>/, brands/<slug>/
  case Directory(dir: Path)              // <dir>/casino/, <dir>/tenants/<name>/

  def settings: Path
  def values(slug: String): Path
  def lock(tenant: String): Option[Path] // None for Local
  def tenants: Vector[String]            // brands/ for Local; tenants/ with a values.json for Directory
  def project(slug: String, inst: Installation): String
```

Chosen by `Where.from(args, env, root)`: `--installation-dir`, else `CASINO_INSTALLATION_DIR`, else
`--installation <name>` as `Local`. Both a directory and a local overlay's name: refused.

## Version lock (FR-007, R2)

```scala
final case class Lock(path: Path, entries: Lock.Entries)
object Lock:
  enum Entries:
    case Brand(modules: ListMap[String, Version])   // core required
    case Shared(version: Version)
  enum Version:
    case Release(semver: String)                    // 1.4.0; a tag v1.4.0 must exist
    case Build(run: Long, attempt: Int)             // 0.0.0-t<run>-<attempt>; test installations only
```

Checks (R4), each a refusal naming the lock's path and the entry: unknown module; not a release /
build off a test installation; no `core`; a dependency absent; a version outside a dependency's
range; a lock beside `--modules`, `--version` or `--channel`; any lock on an installation the vendor
serves (FR-013).

## Status against a lock (FR-010, R6)

| Line | Meaning |
|---|---|
| `differs <m>: running <a>, locked <b>` | a service of `<m>` runs at an image tag other than the lock's |
| `missing <m>: locked <b>, not running` | the lock names it; none of its services runs |
| `unlocked <m>: running <a>` | its services run; the lock does not name it |

Any line → exit 1.

## Module change fact (FR-012, R7)

The existing `contract.facts.ModuleChange` on `platform.modules`, keyed by the module: `module`,
`change` (`applied` the first time, `moved` after), `version`, `channel` (absent for a lock), `actor`
(the operator's subject from their sign-in), `at` (set by `players`). The contract's change words
gain `applied` and `moved`, and `players` joins the topic's producers (found during implementation,
T022: the schema admitted only the agent's six words).

## Readiness facts (R8)

`Facts` keeps the vendor's names. From `GET /installation`:

| ankka 057 field | vendor fact |
|---|---|
| `backups.target` / `backupTarget`, `copyRequired`, `sharesFailureDomain` | `backups.*` (as today) |
| `broker.nodes`, `defaultCopies`, `minInSync` | `broker.*` |
| `retention.unbounded: true` | `topics.longestRetention = unbounded` |
| `retention.longest: "30d"` | `topics.longestRetention = 30d` |
| `erasure.enabled`, `keyringInstances` (absent until ankka 042) | `erasure.*` |
| `platformVersion` | the runtime check's version (R11), not a readiness fact |

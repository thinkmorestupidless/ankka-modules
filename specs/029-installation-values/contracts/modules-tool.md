# Contract: the modules tool, amended by spec 029

Amends spec 021's `contracts/modules-tool.md`. Exit codes, refusal lines and local mode are as
there, except where this file says otherwise.

## One new argument

`--installation-dir <path>`, or `CASINO_INSTALLATION_DIR`: the installation's directory
(`data-model.md`). With it, every command that names a brand or a shared project reads the
installation's settings, the tenant's values and its version lock from the directory. Refused,
before anything else:

| Refusal | When |
|---|---|
| `refused --installation <name> is not <INSTALLATION>, which <dir>/casino/settings.env names` | both given and different |
| `refused <name> is a local installation (installation/overlays/<name>) and <dir> is an installation's directory: name one` | a directory beside a local overlay's name |
| `refused no values for '<slug>' in <dir>/tenants/<slug>/values.json` | the directory holds no such tenant (the path it looked at) |

Without it, every command behaves as spec 021 says (`installation/overlays/<name>/`,
`brands/<slug>/`).

## Commands

| Command | With a directory |
|---|---|
| `validate <values.json>` | the values; their lock when present (R4); the settings (R9); with `--real-money`, the conditions: platform facts from `GET /installation`, the casino's from the settings (R8) |
| `validate --all` | every tenant under `<dir>/tenants/` against this checkout's manifests and schemas, its lock, and the settings; without the directory, as today plus the settings check of `dev-kind` |
| `render <slug>` | from the lock when present (versions and order); `--modules`, `--version` and `--channel` beside a lock are refused; prints `note the runtimes were not checked: no control plane was asked` |
| `apply <slug>` | requires the lock; refuses before any call per R4; applies per R5; records each module per R7; the project is the slug in `ORGANIZATION` (R12) |
| `apply shared/<project>` | the shared project at its lock's version, with its settings references resolved (R13) |
| `status <slug>` | as today, then the comparison with the lock (R6); exit 1 when it differs |
| `values push`, `secrets`, `hostnames`, `realm` | read the tenant's values from the directory; otherwise unchanged |

## Lines added to the output

```text
lock <dir>/tenants/goldvibe/modules.lock: core 0.4.0, casino 0.4.0
note module engagement is running and absent from the lock: not removed
recorded casino moved 0.3.0 -> 0.4.0 (platform.modules)
failed recording casino: <reason>
differs casino: running 0.3.0, locked 0.4.0
missing engagement: locked 0.4.0, not running
unlocked support: running 0.3.0
note the runtimes were not checked: no control plane was asked
```

## Refusals added (all before the first call)

```text
refused <lock>: modules.<m>: no manifest describes module '<m>'
refused <lock>: modules.<m>: '<v>' is not a release (no tag v<v>)
refused <lock>: modules.<m>: '<v>' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds
refused <lock>: modules: core is required
refused <lock>: modules.<m>: depends on <d>, which the lock does not name
refused <lock>: modules.<m>: <m> <v> needs <d> <range>; the lock names <d> <w>
refused <lock>: a version lock decides the versions; --version, --channel and --modules are not taken beside it
refused <lock>: installation <name> has a vendor (<url>): the entitlement decides versions there
refused <settings>: <KEY>: <fact> is reported at GET /installation; settings state no platform fact
refused <settings>: <KEY>: set by the platform's own overlay and read by nothing here
refused <settings>: TRUST_TEST_ADDRESS: renamed TEST_INSTALLATION (spec 029 FR-019)
refused <settings>: ORGANIZATION: an installation's directory needs the organisation its projects are made in
refused real-money: FR-040 the test installation: TEST_INSTALLATION=true (from <settings>)
```

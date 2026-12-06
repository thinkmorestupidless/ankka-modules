# Quickstart: an installation's values live with the installation

**Before every `just` or `sbt` run of this branch**: `export CASINO_VERSION=0.2.0-029-SNAPSHOT`. Other
worktrees publish the contract as `0.2.0-SNAPSHOT` over each other in `~/.ivy2`; this branch publishes
and resolves its own.

How to see spec 029 work. Everything below runs on this machine with the in-memory control plane
or `ankka local up`; nothing needs a real installation.

## 1. The suites

```bash
just test                       # the root build: contract and the modules tool (InstallationFeatures, LockSuite, SettingsSuite, WhereSuite, ReadinessSuite)
just features                   # 0 findings
just service players test       # the module change route
just service players describe-check   # unchanged: the route is an operator route, not a player route
```

## 2. An installation's directory by hand

```bash
dir=$(mktemp -d)
mkdir -p $dir/casino $dir/tenants/goldvibe
grep -v -E '^(PLATFORM_VERSION|BACKUP_|ERASURE_|BROKER_|TOPIC_|CLOUD_|SECRET_BACKEND|OBJECT_STORE|OTLP_ENDPOINT)' \
  installation/overlays/dev-kind/settings.env | sed 's/^INSTALLATION=.*/INSTALLATION=example/' > $dir/casino/settings.env
echo ORGANIZATION=eitheror >> $dir/casino/settings.env
cp brands/goldvibe/values.json $dir/tenants/goldvibe/
echo '{"modules":{"core":"0.0.0-t1-1","casino":"0.0.0-t1-1"}}' > $dir/tenants/goldvibe/modules.lock
```

| Command | Expect |
|---|---|
| `just modules validate --all --installation-dir $dir` | refused: `modules.core: '0.0.0-t1-1' is a build; only an installation marked for tests …` |
| `echo TEST_INSTALLATION=true >> $dir/casino/settings.env` then the same | `valid values goldvibe`, the lock's line, `calls: 0` |
| `just modules render goldvibe --installation-dir $dir` | the plan, identical to `just modules render goldvibe --installation dev-kind --version core=0.0.0-t1-1,casino=0.0.0-t1-1` but for the note that the runtimes were not checked (SC-005) |
| `just modules render goldvibe --installation-dir $dir --version core=0.3.0` | refused: a lock decides the versions |
| `echo BROKER_REPLICAS=3 >> $dir/casino/settings.env` then `validate --all` | refused naming `BROKER_REPLICAS` and `GET /installation` |
| `just modules render goldvibe --installation dev-kind` (no directory) | renders from `brands/goldvibe/`: the example brand stays beside the modules |

## 3. On `ankka local up` (optional)

With the local installation up (`ankka local up`, memory: never `down --volumes`), a directory like
the one above with `INSTALLATION` the local installation's name and the builds the local images carry:
`apply goldvibe --installation-dir $dir` applies core then casino, prints `recorded core applied …`
and `recorded casino applied …`; `status goldvibe --installation-dir $dir` exits 0; changing the
lock's casino version makes `status` print `differs casino: …` and exit 1.

## 4. After the build, for the person

- Add `specs/029-installation-values/handover/gke/` to the installation's directory in
  `ankka-deployments` (the overlay, `cloud-armor.yaml`, and the settings less the refused lines,
  plus `ORGANIZATION`).
- Tag the first release (`v0.3.0` or whatever the person chooses): until a `v*` tag exists, a lock
  can name only a test build (research, "No release has been tagged").

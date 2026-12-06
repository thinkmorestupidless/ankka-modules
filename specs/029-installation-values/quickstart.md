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

`ankka local up` at ankka 0.18.0 runs the services under docker compose with no control plane
(`cli/.../local/LocalUp.scala`), so `apply` and `status`, which ask one (`ANKKA_URL`), have nothing to
ask there (review 2026-12-06). §3 needs an installation with a control plane and a base domain: ankka's
kind install (`kustomization/deploy-local.sh`, base domain `127.0.0.1.sslip.io` by default) or spec 033's
ephemeral one. There the control plane names an exposed service's `hostname` (`ServiceEndpoint.scala:525`),
which is where `apply` posts each record.

Recording needs a person to sign in: one in the operators' realm `eitheror` holding `platform_admin`
(the only role with `modules.record`). Set `CASINO_KEYCLOAK_ADMIN_USERNAME` and `_PASSWORD` so `apply`
makes the realm and its `casino-cli` before the sign-in (without them, run `just modules realm goldvibe
--installation-dir $dir` first). No step of the tool creates the person: on the local installation,
`local/guyanabet/operator-token.sh` makes `ops@guyanabet.test` (run it once the realm exists); on another
installation the Keycloak administrator makes the first one, and the backoffice invites the rest. On the
brand's first apply (no `players` running), core is applied and recorded once its services are Ready.

### Results (T030, 2026-12-06, after `7658a4f2`)

§1, all passing:

- `just test`: the contract 361 passed (17 ignored); the second build 36 passed; the modules tool 370
  passed (27 ignored), 0 failed; `describe-diff.test: ok`; `go test ./...` in `tests/` 30 packages ok.
- `just features`: 0 findings in 1760 scenarios and 31 specs.
- `just modules validate --all`: `valid values goldvibe`, `valid values guyanabet`, `valid settings
  installation/overlays/dev-kind/settings.env`, `calls: 0`.
- `just service players test`: 557, 555 passed, 2 skipped, 30 ignored, 0 failed.
- `just describe-check players` (the recipe's name; §1's `service players describe-check` is the same
  check): `services/players/openapi.player.json is current`.
- `just backoffice-test`: typecheck clean; 52 files, 741 tests passed.

§2, run with `dir` under the session's scratch directory. The grep above keeps dev-kind's
`TEST_INSTALLATION=true` (T007 put it there), so the first row was run with that line removed:

| Row | Result |
|---|---|
| validate, not marked | refused, exit 1: `modules.core: '0.0.0-t1-1' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds`, and the same for `casino`; `valid settings`; `calls: 0` |
| validate, marked | exit 0: `valid values goldvibe`, `lock …/tenants/goldvibe/modules.lock: core 0.0.0-t1-1, casino 0.0.0-t1-1`, `valid settings …`, `calls: 0` |
| render from the directory | the plan, then `note the runtimes were not checked: no control plane was asked`; against `render goldvibe --installation dev-kind --version core=0.0.0-t1-1,casino=0.0.0-t1-1 --modules casino` the only difference is the `lock …` line (both print the note, as neither asks a control plane) |
| render with `--version core=0.3.0` | refused, exit 1: `a version lock decides the versions; --version, --channel and --modules are not taken beside it`, `calls: 0` |
| `BROKER_REPLICAS=3` then validate | refused, exit 1: `…/casino/settings.env: BROKER_REPLICAS: broker.nodes is reported at GET /installation; settings state no platform fact` |
| render on dev-kind, no directory | renders `project goldvibe (brand goldvibe)` from `brands/goldvibe/`, ending with the runtimes note |

SC-004's search (`eitheror-prod`, `europe-west1`, `casino-edge-policy` outside `specs/`, the release
registry `europe-west1-docker.pkg.dev/eitheror/casino` excluded) finds four lines, all registries rather
than an installation's: `.github/workflows/release.yml` (`registry: europe-west1-docker.pkg.dev`, twice)
and the test fixture `tools/modules/src/test/resources/manifests/predictions.json`
(`europe-west1-docker.pkg.dev/eitheror/predictions/…`).

§3 was not run: no local installation was up, and this build does not start one.

## 4. After the build, for the person

- Add `specs/029-installation-values/handover/gke/` to the installation's directory in
  `ankka-deployments` (the overlay, `cloud-armor.yaml`, and the settings less the refused lines,
  plus `ORGANIZATION`).
- Tag the first release (`v0.3.0` or whatever the person chooses): until a `v*` tag exists, a lock
  can name only a test build (research, "No release has been tagged").

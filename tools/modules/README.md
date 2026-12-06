# ankka-casino, the modules tool

> Vendor manifest schema: `src/main/resources/ankka-vendor-manifest.schema.json`, written by hand from
> ankka-vendor spec 004 `contracts/manifest.md` (branch `004-modules`, the contract as of ca846e8, which adds the broker facts `defaultCopies` and `minInSync`; no published schema yet).
> `ankka casino schema-sync` replaces it with `ankka vendor modules schema` and rewrites this line.

The tool that turns a brand's values and the modules' manifests into what runs in the brand's
project (spec 021, `specs/021-core-and-modules/contracts/modules-tool.md`). Its binary is
`ankka-casino`, so under ankka 056 it is `ankka casino …`; `just modules …` runs it from sbt.
A module's manifest is `modules/<module>/module.json`; a brand's values are
`brands/<slug>/values.json` for the local installation's brands, and `<dir>/tenants/<slug>/values.json`
in a real installation's directory (spec 029, below). With a vendor, ankka-vendor's agent applies the modules a brand is
entitled to and this tool supplies the values; without one (local mode) the tool plays the agent.

```bash
just modules validate --all                                        # every manifest and values file, no call
just modules validate modules/casino/module.json                   # one manifest: the vendor's schema, then the contract
just modules validate --all --installation-dir <dir>                # an installation's directory: its settings and every tenant
just modules validate <dir>/tenants/<slug>/values.json --installation-dir <dir> --real-money
just modules render goldvibe --modules casino --version core=0.3.0,casino=0.3.0
just modules values push goldvibe --organization <tenant>          # through the vendor; locally --installation dev-kind
just modules secrets goldvibe --installation dev-kind --secrets ~/casino-secrets.env
just modules hostnames goldvibe --installation dev-kind
just modules realm goldvibe --installation dev-kind
just modules apply goldvibe --installation dev-kind [--modules casino] # local mode only; refuses a service with no build
just modules apply shared/payments/manifest.json --installation dev-kind
just modules status goldvibe --installation dev-kind
just modules render goldvibe --installation-dir <dir>              # from the tenant's version lock
just modules apply goldvibe --installation-dir <dir>               # brings the brand to its lock; records each module moved
just modules apply shared/payments --installation-dir <dir>        # the shared project at its lock's version
just modules status goldvibe --installation-dir <dir>              # differs / missing / unlocked against the lock; exit 1 on any
just modules release render v0.3.0 --out target/release            # what release.yml publishes
just modules schema-sync                                           # the vendor's manifest schema, through the plugin
just modules recordings check                                      # tests/port is well formed (spec 001 SC-006)
just modules specs established                                     # every requirement names its source (spec 001 FR-031)
```

Exit codes: 0 done or valid; 1 refused or failed; 2 the command itself is wrong. Every refusal is
found before the first call, one line each.

## Where it connects

- **ankka**: as the `ankka` CLI does: `ANKKA_URL`, `ANKKA_TOKEN`, `ANKKA_CA`, else `~/.ankka/config.json`
  (so `ankka login` serves both). The login's token is read again before each call and renewed with
  `ankka whoami` within 30 s of expiring or on a `401`, so a long `apply` outlives it; a token given in
  `ANKKA_TOKEN` is used as it is. `--organization` (or `ANKKA_ORGANIZATION`) names the organisation a
  new project is created in locally, and the vendor's tenant otherwise.
- **ankka-vendor**: through its plugin, `ankka vendor …` (or the command `CASINO_VENDOR_COMMAND` names):
  `modules get` for a channel's versions, `tenants values set` for `values push`, `modules schema` for
  `schema-sync`, and in the release, `modules publish`. Never a secret.
- **The casino's Keycloak**: the values' `keycloak.issuerBase`, as the master realm's administrator from
  `CASINO_KEYCLOAK_ADMIN_USERNAME` and `CASINO_KEYCLOAK_ADMIN_PASSWORD`; trusted with `CASINO_KEYCLOAK_CA`,
  else `ANKKA_CA`. Without them the realm is not touched and the tool says so. `CASINO_KEYCLOAK_URL`
  names another Keycloak, such as the one a service runs beside it locally.
- **The person's sign-in** (spec 029 research R7): `apply` from a version lock signs the person in by
  device code at the casino's Keycloak (`CASINO_KEYCLOAK_URL`, else the values' issuer base), operators'
  realm, public client `casino-cli`; it prints the address and the code and waits. The token is kept in
  memory for the run and refreshed there; nothing is written to disk. Only a lock that changes a module
  signs anyone in: a re-apply that records nothing asks for no sign-in. Before the sign-in, with a Keycloak
  administrator (above), `apply` makes the operators' realm and `casino-cli` as the realm step does
  (`changed realm eitheror created`, `changed client casino-cli added …`), since the realm step itself runs
  after the modules; a realm made now is followed by a `note` that the person signing in must already be a
  `platform_admin` in it (below). Without an administrator, a realm lacking `casino-cli` is refused before
  any write: `refused the operator's sign-in: the operators' realm has no casino-cli client; run realm
  <slug> first (it needs CASINO_KEYCLOAK_ADMIN_USERNAME and CASINO_KEYCLOAK_ADMIN_PASSWORD)`. Only
  Keycloak's own answers for a missing realm (`404` `Realm does not exist`) or client (`401`
  `invalid_client`) read as that; any other `404` (a wrong `CASINO_KEYCLOAK_URL`, a proxy's) is refused
  with its status and body, naming the address asked.
- **Who signs in**: a person in the operators' realm (`eitheror`) holding `platform_admin`, the only role
  carrying `modules.record`. No step of this tool creates that person: the realm file holds no user, and
  the backoffice invites operators only for an operator already signed in. On a new installation, the
  first one is made once, out of band, by the Keycloak administrator, in the `eitheror` realm after the
  realm exists (`realm <slug>`, or the first `apply`, which makes it and then waits at the sign-in);
  `local/guyanabet/operator-token.sh` does it for the local installation. Every later operator is invited
  from the backoffice as today.
- **players**: before writing each module's services, `apply` from a lock posts the change to the
  brand's `POST /v1/casino/brands/<slug>/modules/changes` as the signed-in person (permission
  `modules.record`, held by `platform_admin` alone), which publishes it on `platform.modules`. Core
  with no `players` running yet (a brand's first apply) is posted once its services are Ready; a core
  the lock moves is posted to the `players` still running.
- **Secrets**: `--secrets <file>` holds `<secret>/<KEY>=<value>` lines, kept outside the repository. A
  secret key of `contract/keys.md` is filled into the project secret `tenant-values` from the line its
  row names; each secret the values declare is set as it is. Straight to the brand's project.

## Local mode

An installation is local when its overlay's `settings.env` has no `VENDOR_URL` and `ANKKA_VENDOR_URL`
is unset. `apply <slug>` then plays the vendor's agent, in its order:

1. **Real money**: a brand with `realMoney: true` is refused before any write on an installation marked
   for tests (`TEST_INSTALLATION=true`), naming the mark, before any fact is read; otherwise unless the
   core's `requires[]` holds against what the control plane reports at `GET /installation` (spec 029
   FR-015), and the casino's own conditions (an unsigned provider's source addresses) against the
   settings. A fact not reported, or a control plane not reached, is unmet, naming it. The platform's
   version for the runtime check is `GET /installation`'s too; `render` and `validate`, which ask no
   control plane, print `note the runtimes were not checked: no control plane was asked`.
2. **Project**: created if absent. A deleted project's id is never reusable.
3. **Values**: the brand's values and the derived keys into `tenant-values` (entries merge, so the
   secret keys `secrets` set stay).
4. **Each module**, `core` first and each after its dependencies: every key it names present in
   `tenant-values`, else the module is held naming the key, and so is every module depending on it;
   its topics with their contracts; its services in manifest order, each waited for until Ready (a
   paused one is noted and not waited out, a failed one fails the module at once, and one applied only
   by `--allow-unbuilt` is not waited for at all); their exposure; the grants it makes (locally the tool
   is the project's owner and makes them).
5. **Hostnames** the values name, where the platform has custom hostnames.
6. **Realm**: `eitheror` from `brands/_realm/eitheror-operators.json` when the installation lacks it,
   `casino-<slug>`, and `brand_<slug>` in `eitheror`.

`changes: 0` on a second apply means the installation already holds it.

## An installation's directory and its version lock (spec 029)

A real installation keeps its settings and its tenants outside this repository (`installation/README.md`),
named with `--installation-dir <dir>` or `CASINO_INSTALLATION_DIR`; beside it `--installation` must name the
settings' `INSTALLATION`, and a local overlay's name is refused. Its settings must name `ORGANIZATION`, where a
brand's project (its slug) and a shared project's are made. Each tenant's `modules.lock` says what it runs:

```text
{ "modules": { "core": "0.3.0", "casino": "0.3.0" } }   // a brand
{ "version": "0.3.0" }                                   // a shared project
```

A version is a release, whose manifest the tool reads from the tag `v<version>`, or, only where the settings
say `TEST_INSTALLATION=true`, a test run's build `0.0.0-t<run>-<attempt>` (the working tree's manifests). The
lock is checked before any call: an unknown module, a version that is no release, `core` absent, a dependency
absent or outside its range (a dependency locked at a build is not compared with a range), `--modules`,
`--version` or `--channel` beside it, and a lock on an installation with a vendor are refused. `apply`
requires the lock, notes a running module the lock does not name (`note module <m> is running and absent from
the lock: not removed`) and never removes it, and prints per module moved `recorded <m> applied <v>` or
`recorded <m> moved <a> -> <b>` (`(platform.modules)`), or `failed recording <m>: …`, which makes the exit 1
and stops the apply there: the module is not written (core on a brand's first apply is, being recorded
after it), nor any after it, nor the hostnames or the realm; what was written stays. The next `apply`
records and applies each module not written, as the lock still differs from it. A module already at its locked version is not recorded. `render` from a lock with
`ANKKA_URL` set says what would change in the project.

The settings hold only the casino's own: `validate` (and every command that reads them) refuses a line
stating a fact the control plane reports (`BACKUP_POINT_IN_TIME`, `BACKUP_OFF_CLUSTER_COPY_REQUIRED`,
`ERASURE_ENABLED`, `ERASURE_KEYRING_REPLICAS`, `BROKER_REPLICAS`, `TOPIC_COPIES`, `BROKER_MIN_IN_SYNC`,
`TOPIC_LONGEST_RETENTION`, `PLATFORM_VERSION`), one the platform's own overlay sets, and `TRUST_TEST_ADDRESS`,
renamed `TEST_INSTALLATION`. An installation with a vendor
is refused, naming it: there the agent applies, from the entitlements eitheror staff make in the
vendor's console.

The shared projects (`shared/*/manifest.json`) are applied as spec 001 applied them; a brand manifest
is refused, since a brand is applied from its values.

## What "platform lacks" means

The status and the apply say so where ankka 0.11 cannot yet do what a manifest asks. Each line goes
when the ankka spec that removes it ships; nothing here works around one.

| Note | Removed by |
|---|---|
| `retention unset: platform lacks 043` | ankka 043: a topic declared with its retention and copies |
| `grants: platform lacks 040` | ankka 040: grants made and read, `Callers.granted` |
| `hostname … waits: the platform has no custom hostnames` | ankka's custom hostnames on the installation |
| a fact `GET /installation` does not report is unmet | nothing: it is the rule. ankka 0.18.0 reports backups, `broker`, `retention` (ankka 057) and `erasure` (ankka 042); `broker.nodes` only where the installation sets `ANKKA_BROKER_NODES` |

## Reading `status`

`status <slug>` says whether the installation is fit for real money and each condition with its
source (`GET /installation` for the platform's four, the settings file for the casino's own), then each module (`--modules`, else every module with a service in the project) with its
services (lifecycle, generation, image), topics and grants, then the realm. Through a vendor, the
module entity is the agent's (`GET /vendor/modules`, which players' operator page passes through). On an
installation's directory it then names the lock and prints `differs <m>: running <a>, locked <b>`,
`missing <m>: locked <b>, not running` and `unlocked <m>: running <a>`, exiting 1 on any.

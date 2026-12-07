# installation

What the casino adds to an ankka installation. ankka itself is installed from the ankka repository's
overlays (the `ankka-platform` skill: `kind` locally, `kustomization/overlays/cloud` for a cloud); this
directory holds the components every installation's casino overlay is built from, and the one local
installation.

## What stays here, and what an installation's directory holds (spec 029)

This repository keeps (spec 029 FR-002):

- the components: `base/` (the namespace and the casino's Keycloak, `base/keycloak`), the same for every
  installation;
- the local installation `overlays/dev-kind`, the local kind cluster `ankka`, which never takes real money;
- its brands, under `brands/`: `goldvibe`, the example, and `guyanabet`, spec 027's reference-site brand,
  both on `dev-kind` only and never taking real money.

Every other installation keeps its own in a directory of its own outside this repository, in practice
`ankka-deployments/clusters/<installation>/` (spec 029 FR-001, `data-model.md`):

```text
<dir>/casino/kustomization.yaml       the installation's overlay over this repository's components, at a release
<dir>/casino/settings.env             the installation's settings
<dir>/tenants/<slug>/values.json      a brand's values (spec 021's values contract)
<dir>/tenants/<slug>/modules.lock     the brand's version lock
<dir>/tenants/<shared project>/modules.lock
```

The modules tool reads it with `--installation-dir <dir>` (or `CASINO_INSTALLATION_DIR`); without it, it
reads `overlays/<name>/` and `brands/<slug>/` here. eitheror's GKE overlay left on 2026-12-06 with its
Cloud Armor attachment, which stays that installation's own; the files to move are in
`specs/029-installation-values/handover/gke/`. No file here names a real installation's cloud account,
address or hostname, and no file in an installation's directory holds a secret's value (FR-004).

## The components and their releases (spec 029 FR-003)

An installation's overlay consumes the components at a release of this repository, naming the release it
was written against:

```yaml
resources:
  - https://github.com/thinkmorestupidless/ankka-casino//installation/base?ref=v<version>
```

A component's meaning changes only with a release whose notes say so (`modules/README.md`, *What the tag
does*); moving an overlay's `ref` is a reviewed change in the installation's repository.

## The settings

- `overlays/<name>/settings.env`, or `<dir>/casino/settings.env` — the casino's own settings of one
  installation (spec 029 FR-016): its name (`INSTALLATION`), the casino's Keycloak addresses, the player
  site's base, the payment providers' addresses and the gateway's public address for them, an unsigned
  payment provider's source addresses, the edge protection in front of the gateway, the test mark, the
  organisation its brands' projects are made in (`ORGANIZATION`, required in an installation's directory)
  and `VENDOR_URL`. kustomize renders them into the `casino-installation` ConfigMap. The modules tool
  refuses, naming the line, one stating a fact the control plane reports at `GET /installation`
  (`BACKUP_POINT_IN_TIME`, `BACKUP_OFF_CLUSTER_COPY_REQUIRED`, `ERASURE_ENABLED`, `ERASURE_KEYRING_REPLICAS`,
  `BROKER_REPLICAS`, `TOPIC_COPIES`, `BROKER_MIN_IN_SYNC`, `TOPIC_LONGEST_RETENTION`, `PLATFORM_VERSION`), one
  the platform's own overlay sets and nothing here reads (`CLOUD_PROVIDER`, `CLOUD_ACCOUNT`, `CLOUD_LOCATION`,
  `SECRET_BACKEND`, `OBJECT_STORE`, `OTLP_ENDPOINT`), and `TRUST_TEST_ADDRESS`, renamed. Whether an
  installation is fit for a brand that takes real money (spec 001 FR-035 to FR-038) is decided from what its
  control plane reports at `GET /installation` alone, by the vendor's installation fact names (spec 021
  research R6; spec 029 FR-015), and the platform's version for the runtime check likewise (FR-020).
- `VENDOR_URL` in the settings marks an installation whose brands ankka-vendor serves: there the vendor's
  agent applies modules from entitlements and `ankka casino apply <slug>` refuses, naming the vendor. Settings
  without it (dev-kind) are local: the tool plays the agent. `ANKKA_VENDOR_URL` in the environment has the
  same effect for one shell.
- `TEST_INSTALLATION=true` marks an installation for tests (spec 029 FR-019, which renamed spec 034 FR-012's
  `TRUST_TEST_ADDRESS`, now refused; dev-kind only). The modules
  tool derives it to the key `casino-trust-test-address`, which `players` reads as
  `CASINO_TRUST_TEST_IP_HEADER`: there a caller's `x-test-ip` header is taken as its address, so suites and
  scenarios can play a player from anywhere. Two locks keep it from real money: the tool refuses a real-money
  brand on an installation marked for tests, naming the mark, before any fact is read, and `players` refuses to start with it
  and `CASINO_REAL_MONEY` both true. Unset or anything but `true` is not marked. Only a marked installation
  runs a test run's build (`0.0.0-t<run>-<attempt>`) named in a version lock.
- `GIGADAT_WEBHOOK_SOURCE_IPS` is the list of addresses Gigadat's webhook is sent from (spec 034 FR-013):
  comma-separated CIDRs or bare addresses, IPv4 or IPv6, read by psp-gateway through
  `setting:GIGADAT_WEBHOOK_SOURCE_IPS` in `shared/payments/manifest.json`. Gigadat signs nothing, so its
  webhook from any other address (the last `X-Forwarded-For` entry, the one ankka's edge appends) is
  answered `403 forbidden` and Gigadat sends it again. Empty turns the check off, with one warning at start;
  malformed stops the gateway starting. dev-kind leaves it empty. The modules tool refuses a real-money
  brand on an installation that sets `GIGADAT_BASE_URL` and leaves the list empty or malformed, naming the
  payment provider's source addresses; the vendor's agent does not run this check, so a real-money brand is
  applied with the tool until it does. Before setting it on a cloud installation, confirm what the edge's last
  entry is there (spec 034 quickstart §5).

`overlays/dev-kind` routes the casino's Keycloak through ankka's gateway at `auth-casino.<base>` (a cloud
installation's overlay needs the same for its own hostname, and `KEYCLOAK_JWKS_BASE`). Keycloak's issuer is the
installation's `KEYCLOAK_ISSUER_BASE`, port included; services read its keys at `KEYCLOAK_JWKS_BASE`, inside the
cluster, since a pod may not resolve the public name to Keycloak. The `eitheror` realm is expected to exist before a
brand is applied: the modules tool imports it from `brands/_realm/eitheror-operators.json` when it is
missing, with the staff audience `eitheror-casino` on every client, and adds `brand_<slug>` to it.
dev-kind keeps the development Keycloak's database on a volume, so the realms survive a restart.

The Keycloak administrator's credential is never in this repository: create
`casino-keycloak-admin` (`username`, `password`) in the `casino-identity` namespace out of band.

## The `tools` project (spec 020)

`shared/tools/manifest.json` deploys the game provider simulator to `dev-kind` or a pre-production
installation; the modules tool refuses it with `--real-money`. Its operator routes admit the `eitheror`
realm's `platform_admin`, the brand's `brand_<slug>` for that brand's runs, and `brand_tools` for the
scenario library and the status (spec 020 research R2). Create the realm role `brand_tools` in the
`eitheror` realm when someone other than a platform administrator runs the simulator; until then
`platform_admin` reaches every route.

## psp-stub on dev-kind (spec 005)

`overlays/dev-kind/psp-stub.yaml` runs the nine payment-provider stubs in the `casino-stubs` namespace, and
`settings.env` names each one as the gateway's base URL for that provider (`setting:<KEY>` in
`shared/payments/manifest.json`; a production installation leaves them unset, so its gateway refuses every
provider by name until an operator sets each). The image is built from `tests/` and `kind load`ed; the stub's
webhooks go back through ankka's gateway by the public name and trust the local certificate authority from
a ConfigMap created out of band. Both commands are at the top of `psp-stub.yaml`. DreamzPay's relay page sends
the player's browser to the stub, which a host browser cannot reach at the cluster address: exercise the kind
installation with a server-reached provider.

Inside the local cluster a gateway hostname resolves to the pod itself. `overlays/dev-kind/gateway-dns.sh`
(run once after ankka's `just up`; idempotent) adds a CoreDNS rewrite so `*.127.0.0.1.sslip.io`
reaches the gateway, on 443, from any pod: what lets the simulator call a brand as an outside caller
(spec 020 research R3).

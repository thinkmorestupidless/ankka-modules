# installation

eitheror's own ankka installations and what the casino adds to them. ankka itself is installed from
the ankka repository's overlays (the `ankka-platform` skill: `kind` locally, `kustomization/overlays/cloud`
for a cloud); this directory holds what sits beside it.

| Overlay | Where | Takes real money |
|---|---|---|
| `overlays/dev-kind` | the local kind cluster `ankka` | never |
| `overlays/gke` | eitheror's GKE, behind Cloud Armor | once every condition of spec 001 FR-040 holds |

- `base/keycloak` — the casino's own Keycloak (spec 001 FR-019): the `casino-<slug>` realm per brand and
  the `eitheror` realm, separate from ankka's identity provider, which authenticates ankka's operators only.
- `overlays/<name>/settings.env` — the installation's settings that decide whether a brand may take real
  money (FR-034 to FR-039). kustomize renders them into the `casino-installation` ConfigMap, and the modules
  tool reads the same file for its readiness check (`ankka casino validate <values> --installation <name>
  --real-money`), mapped to the vendor's installation fact names (spec 021 research R6). Where the control
  plane answers `GET /installation`, its facts win over the file; a fact neither reports is unmet.
- `VENDOR_URL` in an overlay's `settings.env` marks an installation whose brands ankka-vendor serves: there
  the vendor's agent applies modules from entitlements and `ankka casino apply <slug>` refuses, naming the
  vendor. An overlay without it (dev-kind today) is local: the tool plays the agent. `ANKKA_VENDOR_URL` in
  the environment has the same effect for one shell. Neither overlay sets it yet; the gke overlay gains
  it when the vendor serves eitheror's GKE installation.
- `TEST_INSTALLATION=true` marks an installation for tests (spec 029 FR-019, which renamed spec 034 FR-012's
  `TRUST_TEST_ADDRESS`, now refused; dev-kind only). The modules
  tool derives it to the key `casino-trust-test-address`, which `players` reads as
  `CASINO_TRUST_TEST_IP_HEADER`: there a caller's `x-test-ip` header is taken as its address, so suites and
  scenarios can play a player from anywhere. Two locks keep it from real money: the tool refuses a real-money
  brand on an installation marked for tests, naming the test address, and `players` refuses to start with it
  and `CASINO_REAL_MONEY` both true. Unset or anything but `true` is not marked.
- `GIGADAT_WEBHOOK_SOURCE_IPS` is the list of addresses Gigadat's webhook is sent from (spec 034 FR-013):
  comma-separated CIDRs or bare addresses, IPv4 or IPv6, read by psp-gateway through
  `setting:GIGADAT_WEBHOOK_SOURCE_IPS` in `shared/payments/manifest.json`. Gigadat signs nothing, so its
  webhook from any other address (the last `X-Forwarded-For` entry, the one ankka's edge appends) is
  answered `403 forbidden` and Gigadat sends it again. Empty turns the check off, with one warning at start;
  malformed stops the gateway starting. Both overlays leave it empty. The modules tool refuses a real-money
  brand on an installation that sets `GIGADAT_BASE_URL` and leaves the list empty or malformed, naming the
  payment provider's source addresses; the vendor's agent does not run this check, so a real-money brand is
  applied with the tool until it does. Before setting it on gke, confirm what the edge's last entry is there
  (spec 034 quickstart §5).

`overlays/dev-kind` routes the casino's Keycloak through ankka's gateway at `auth-casino.<base>` (the
gke overlay needs the same for its own hostname, and `KEYCLOAK_JWKS_BASE`; not yet written). Keycloak's issuer is the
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
`shared/payments/manifest.json`; the gke overlay leaves them unset, so a production gateway refuses every
provider by name until an operator sets each). The image is built from `tests/` and `kind load`ed; the stub's
webhooks go back through ankka's gateway by the public name and trust the local certificate authority from
a ConfigMap created out of band. Both commands are at the top of `psp-stub.yaml`. DreamzPay's relay page sends
the player's browser to the stub, which a host browser cannot reach at the cluster address: exercise the kind
installation with a server-reached provider.

Inside the local cluster a gateway hostname resolves to the pod itself. `overlays/dev-kind/gateway-dns.sh`
(run once after ankka's `just up`; idempotent) adds a CoreDNS rewrite so `*.127.0.0.1.sslip.io`
reaches the gateway, on 443, from any pod: what lets the simulator call a brand as an outside caller
(spec 020 research R3).

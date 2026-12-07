# Handover: the `gke` installation's casino overlay

Spec 029 (FR-002, research R14) takes `installation/overlays/gke` out of ankka-modules (`ankka-casino` until
2026-10-21; its GitHub repository, which the overlay's ref names, is still `thinkmorestupidless/ankka-casino`): an installation's
overlay, settings and tenants live in the installation's own directory, in practice
`ankka-deployments/clusters/<installation>/`. Nothing is committed to `ankka-deployments` from ankka-modules;
a person moves these files.

This folder names the installation's hostnames and `casino-edge-policy`, which no file in ankka-modules
may (FR-004). It stays here only until the move: delete `specs/029-installation-values/handover/gke/` in
the same change that adds these files to `ankka-deployments`.

## Where each file goes

| File here | Goes to | What it is |
|---|---|---|
| `kustomization.yaml` | `ankka-deployments/clusters/gke/casino/kustomization.yaml` | the installation's overlay over ankka-modules's `installation/base`, at the release it was written against (`?ref=v0.3.0`) |
| `cloud-armor.yaml` | `ankka-deployments/clusters/gke/casino/cloud-armor.yaml` | the Cloud Armor attachment to the gateway's service: the installation's own, not a component (clarification 2026-12-06) |
| `settings.env` | `ankka-deployments/clusters/gke/casino/settings.env` | the casino's own settings (FR-016), without the lines research R9 refuses |

Each brand on the installation then gets `ankka-deployments/clusters/gke/tenants/<slug>/values.json` and
`modules.lock`, and each shared project `tenants/<project>/modules.lock` (spec 029 data-model.md).

## Before the first apply

- `ORGANIZATION=` is empty on purpose: set it to the organisation the brands' projects are made in (FR-021).
  The modules tool refuses an installation's directory that names none.
- `?ref=v0.3.0` names the first release, which is not tagged yet (research, "No release has been tagged").
  Tag it, or change the ref to the release that is.
- What was taken out of the old `settings.env`: `PLATFORM_VERSION` and the eight platform facts (backups,
  erasure, the broker, topic retention) are reported by the control plane at `GET /installation` and must
  be set in the platform's own overlay; `CLOUD_PROVIDER`, `CLOUD_ACCOUNT`, `CLOUD_LOCATION`,
  `SECRET_BACKEND`, `OBJECT_STORE` and `OTLP_ENDPOINT` are the platform's own overlay's. Check that overlay
  carries them before removing anything there.
- Check the directory with ankka-modules at that release:
  `ankka casino validate --all --installation-dir ankka-deployments/clusters/gke`.

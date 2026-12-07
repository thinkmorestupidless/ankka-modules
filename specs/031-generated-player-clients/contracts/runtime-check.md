# Contract: the runtime check

`io.eitheror.casino.modules.Runtimes`, in the modules tool (`ankka casino`).

```scala
/** The runtimes of `named` that a platform at `platform` cannot run; every one when it is not reported. */
def unsupported(platform: Option[String], named: Set[String]): Set[String]
```

**The rule** is ankka's (`Compatibility.supports`): the runtime's major version equals the
platform's, and its minor is the platform's or the one below. Patch versions are not compared.

| Platform | Runtime | Verdict |
|---|---|---|
| 0.18.0 | 0.18.0, 0.18.3, 0.17.0 | supported |
| 0.18.0 | 0.16.3, 0.13.0, 0.19.0 | unsupported |
| 0.16.3 | 0.18.0 | unsupported |
| not reported | any | unsupported |

**Where it is called**: every apply the tool makes, of a brand or of a shared project, whether or
not the brand takes real money, after validation and before anything is deployed. The tool
applies in local mode only. Through the vendor it pushes a brand's values (`values push`), which
name no runtime, and the vendor's agent applies the modules and makes ankka's own check there.

**The platform's version**: `GET /installation`'s `platformVersion`, and nothing else. `apply`
always asks the control plane and refuses as below when the version is not reported; `render` and
`validate`, which ask none, print `note the runtimes were not checked: no control plane was asked`
and refuse nothing. `PLATFORM_VERSION` is in no settings file, and `validate` refuses one that states
it. The tool's own suites apply against an in-memory control plane that reports 0.18.0. (Amended by
spec 029, 2026-12-06, FR-020: the fallback to the overlay's `PLATFORM_VERSION`, and the fixture root
whose `dev-kind` overlay stated 0.18.0, are withdrawn.)

**The refusal** (exit 1, nothing deployed):

```text
refused: the installation dev-kind runs platform 0.16.3, which cannot run runtime 0.18.0
  (named by: core/wallet, core/players, casino/game-provider, …)
  a platform runs runtimes of its own minor version and the one below
```

or `… reports no platform version (from <source>)`.

**Tests**: `RuntimesSuite` (the table above); the apply's suite gains one case each way.
`features/brands/platform-version.feature`'s fourth scenario is bound to it.

# Recordings of the stand-in's operator API

What the original's `fake-st8` answers to the provider's operator API: launch, the games listing, and
free-round provisioning (create, get, cancel, and their refusals). The simulator's
`OperatorApiParitySuite` replays each against the simulator (spec 020 FR-007, constitution I).

## How they were made

`fake-st8` built from source at the original's commit each file names, run locally on its own (its
adapter and substrate addresses pointed nowhere, which the operator API never calls), and driven
twice on fresh ids. Fields that differed between the two runs are under `vary` with the reason; the
games listing's developers and categories are listed there whether or not they happened to differ,
because the stand-in writes them in Go map order (spec 020 research R7).

`OperatorApi_BonusLifecycle.json` was retaken by spec 034 (FR-009, research R11) at the original's
`3eac7e33a` (its `tests/fake-st8` is the same at `origin/main` 263c32f1b), where the operator API's
instances are `{player, status}`, as real ST8's are, with no remaining count (the original's
`b8b9491b4`). The source was taken with `git archive 3eac7e33a tests/fake-st8` into an empty scratch
directory, its checked-in binary deleted, and built with `go build`. The other three files are
unchanged since `21da61f0`: a retake differed only in fresh ids and Go map order. The free-spin
instruction (`/test/free-spin`) has no recording here: it needs a session whose game page has bound a wallet
token, which the brand's adapter issues in answer to the page's check (`main.go:828-870`), and the
adapter again to answer the calls; `fake-st8` run on its own has no adapter; the bound features (`CatalogueFeatures`) hold its shapes.

The recorder that wrote them is `tests/original/record_operator_api.py`: it posts each request shape twice and writes this
directory's files in spec 001's recording shape (`runs: 2`). `just brands recordings check` accepts them.

The parity of a rebuilt brand's answers with the simulator as its provider is not here: it is spec
003's kit, replaying `tests/port/game-provider/`.

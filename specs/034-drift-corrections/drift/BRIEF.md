# Drift classification brief (read-only)

## Background
`~/Documents/projects/eitheror/ankka-modules` (call it MODULES) is a rewrite, as Scala services on the
ankka platform, of the casino and payments system that runs in production from
`~/Documents/projects/eitheror/eitheror-platform` (call it ORIGINAL). The original's behaviour is the
specification. Each MODULES service was ported from ORIGINAL at a pinned commit (its recordings under
`MODULES/tests/port/<service>/` carry the pin). ORIGINAL has kept changing since. We need to know, for
every ORIGINAL commit since the pin, whether MODULES already behaves that way.

## Hard rules
- READ-ONLY. Do not modify, create, stage, commit, checkout, stash or switch anything in either
  repository. Do not run builds, tests, docker, kubectl or any service. Only `git log/show/diff/grep`
  style reads and file reads.
- In ORIGINAL, always read through the ref `origin/main` (e.g. `git -C <ORIGINAL> show <hash>`,
  `git -C <ORIGINAL> show origin/main:<path>`, `git -C <ORIGINAL> grep <pat> origin/main -- <path>`).
  The working tree may be behind; do not trust it and do not update it.
- In MODULES, read the working tree (it is on `main`, up to date).
- The only files you may write are your two output files, named below.
- In zsh do not name a shell variable `path`.

## Inputs
- `/private/tmp/claude-501/s/957880537947/scratchpad/drift/all-commits.tsv`: every non-merge ORIGINAL
  commit from the oldest pin (`21da61f0`, 2026-10-09) to `origin/main`: hash, date, subject.
- MODULES layout: `services/<name>/` (one sbt build each; `README.md` in most), `specs/<nnn>-<name>/`
  (`spec.md`, `research.md`, `contracts/`, often a "Divergences" section saying what was deliberately
  NOT carried over), `features/` (the living scenarios), `contract/`, `modules/`, `sdk/player/`,
  `GLOSSARY.md`, `CLAUDE.md` (the spec table maps specs to services).
- ORIGINAL layout: `substrate/<name>-service/` (Scala), `services/psp-gateway/`, `tl/` and
  `starter-packs/` (TL function packs: business rules that MODULES rewrote inside the owning service),
  Go action handlers, `casino/` and `payments/` (front ends), `specs/` (its own spec-kit history; a
  commit often names its spec number), `tests/e2e`.

## Method
1. From `all-commits.tsv`, and with `git log --no-merges <pin>..origin/main -- <paths>`, take every
   commit after YOUR pin that belongs to your domain (by touched paths and subject). Commits older
   than your pin are already reflected; skip them.
2. For each, read the diff (`git show --stat`, then the parts that matter). Work out the behaviour
   change in one sentence: what a caller, player, operator or downstream system observes differently.
3. Look for that behaviour in MODULES (code first, then spec and features). Do not judge from names:
   open the code. Check the spec's Divergences before calling something missing.
4. Classify:
   - `PORT`: observable behaviour of a capability a MODULES service owns, and MODULES does not do it
     (or does the old thing).
   - `PRESENT`: MODULES already behaves this way (say where: file path).
   - `NA`: no counterpart to port: substrate/twin/TL-runtime/Neo4j/Artery internals, the original's
     infra, deploy, CI, docs, tests only, a bug in machinery MODULES does not have, or a capability a
     MODULES spec deliberately dropped (cite the divergence).
   - `UI`: change only to the original's front ends (player site or backoffice). Say whether the
     MODULES backoffice (`services/backoffice/`, spec 030) or player SDK/site (`sdk/player`,
     `services/player-site/`, spec 027) has a counterpart screen that would need it.
   - `UNSURE`: you could not settle it; say what would.
   A commit that is partly backend, partly UI gets the backend's class, with the UI noted.
5. Be sceptical in both directions. "PRESENT" needs a file and line you actually read. "PORT" needs
   you to have looked where it would be and not found it.

## Outputs (the only files you write)
- `<DRIFT>/<area>.tsv`: one line per commit you classified, tab-separated:
  `hash  class  modules_service  size(S|M|L or -)  one-line behaviour change`
  Include EVERY commit in your domain after your pin, including NA ones.
- `<DRIFT>/<area>.md`: for each PORT and UNSURE item (group commits that are one feature): what
  changed in ORIGINAL (with the key file paths at origin/main and the original spec number if any);
  where MODULES stands (paths you read); which MODULES spec it amends; size (S: under a day, M: days,
  L: a slice of its own); whether new or changed wire shapes mean recordings must be retaken; and any
  dependency on another area. Then a short list of the notable PRESENT findings with their evidence.
  `<DRIFT>` is `/private/tmp/claude-501/s/957880537947/scratchpad/drift`.

## Final message
Under 300 words: counts per class, the PORT items as a list with sizes, anything surprising, and any
commit you saw that seems to belong to no area. No preamble.

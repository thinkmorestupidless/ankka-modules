# Amendments to earlier specs

Each is made in that spec's own files, in the commit that makes it true, as a dated note
("Amended by spec 034, 2026-12-04: …") beside the text it replaces.

| Spec | Text | Becomes |
|---|---|---|
| 001 | `contracts/routes.md`, the `service` class row ("`Acl.allowCallers(Callers.anyInProject, <grantees>)`"); FR-020's sentence on the class | "the services the route names, and for a granted route its grantees"; `contract/access/routes.md` gains a `Callers` column |
| 001 | the realm files and their README | the lockout and event keys; "the tool brings an existing realm to them" |
| 001 | real-money readiness | two tool-side conditions: the payment provider's source addresses; not marked for tests |
| 002 | FR-022 (a deposit refused for a limit) and `contracts/routes.md`, `wire.md` | over a limit follows `captured`; `open-case`; each service route's callers; `wallet/status` loses "the project's services" |
| 003 | FR-008 (ticket), FR-012 (bet) | the kind of game, by R15's table |
| 003 | FR-013, FR-014 | a credit with no debit in a free-rounds session takes the session's grant |
| 003 | FR-025, `contracts/provider-api.md` | status `finished` |
| 003 | `contracts/neighbours.md` rows for the profile and recently played | the two routes of wire.md; `dailyDepositLimit` is not served |
| 004 | FR-019, FR-024, the edge case "a failure that won the race is final" | abandon is a mark; a capture supersedes failed and expired |
| 004 | FR-021 and 010 FR-013 (the automatic refund) | "a case, for an operator to refund at the provider"; no refund is made by the system |
| 005 | the open decision on Gigadat's authentication (`spec.md` ~630) and its Divergences entry | decided: source addresses (R4); the reference parameter |
| 006 | the client address (`research.md` R11) | the last forwarded entry; `customerIp` from players |
| 008 | `contracts/routes.md` service endpoint | `game-profile`, `recently-played`; callers of `/roles`, `/config/{name}`, `/modules`; the caller's address rule replaces "the original's `resolveClientIp`" |
| 010 | FR-026 (case vocabulary), `contracts/routes.md` | `deposit_limit` by the system, `deposit_refused`; `deposit-cases`; `capturedOverLimit` |
| 011 | FR-023, FR-024 | a third way to finalise (the provider reports finished for five minutes); the payment clock |
| 012 | the click's address; the erasure route's caller | the edge's address; body `ip` and `country` believed only from a forwarder; `players` |
| 014 | `sends` caller | `players` |
| 017 | the health route | admits no service |
| 020 | FR-007, FR-013, FR-014, `contracts/st8-wire.md` | `free_credit`, the trailing zero, `batch`, `noDebit`, `finished`; the two shapes that are new to the simulator are named as new |
| 022 | FR-013 | the code now admits `exchange` alone in-project |
| 026 | `contracts/game-contract.md` | `/v1/games` admits the games `PROVIDER_GAMES` names; a spent instance's status is `finished` |
| 030 | research, where status routes admit "the project's services"; `parity.md:102` ("move to review" listed as kept: `kyc` has no such route; corrected to not carried, for the KYC drift spec) | the operator's token alone |

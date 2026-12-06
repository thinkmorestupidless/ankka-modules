# Data model: what stored and carried types gain

Every addition is optional with a default, so a journal written before this spec reads unchanged.
No type is removed. Money is `Long` minor units.

## merchant: `Payment` (event-sourced)

| Addition | Kind | Notes |
|---|---|---|
| `PaymentEvent.Abandoned(at: Instant)` | new event, new manifest | Persisted once, when the payment is open and has no `abandonedAt`. |
| `PaymentState.abandonedAt: Option[Instant] = None` | state | |
| `supersededStatus`, `supersededFailureCode`, `supersededFailureReason: Option[String] = None`, `supersededAt: Option[Instant] = None` | state | Set by the fold of `Captured` over a failed or expired state; the live `failureCode`, `failureReason`, `failedAt`/`expiredAt` are cleared. |

Transitions that change: `open → (abandon) → open, abandonedAt set`; `failed | expired →
(capture) → captured, superseded* set`. `fail` and `expire` still refuse any ended payment.
An existing `Failed(player_abandoned)` event keeps its meaning.

## merchant: `DepositWorkflow`

`recordFailureStep` and `expireStep` pause instead of ending. `capture` is admitted in `Awaiting`,
`Failed` and `Expired`. No state field is added.

## wallet: `DepositFlow` (workflow state)

| Addition | Notes |
|---|---|
| `breach: Option[Breach] = None` with `Breach(reason: String, period: Option[String], limit: Option[Long], used: Option[Long], credited: Boolean)` | `reason` is `over_limit`, `cooling_off` or `excluded`. |
| `caseOpened: Boolean = false` | Set when the `open-case` step has been answered. |

Steps: `check-rg → credit → [open-case] → end` (credit setting); `check-rg → refuse → open-case →
end` (refuse, break, exclusion). `open-case` is retried with backoff and does not hold the outcome.

## responsible gambling

| Type | Addition |
|---|---|
| `BrandSettings` | `capturedOverLimit: String = "credit"` (`credit` or `refuse`); `ChangeSettings.capturedOverLimit: Option[String]`. |
| `RgCase` | `paymentId: Option[String]`, `amount: Option[Long]`, `currency: Option[String]`, `credited: Option[Boolean]`, all `None` by default. `limitValue` and `period` exist. |
| case types | `deposit_limit` (opened by the system for a deposit captured over a limit) and `deposit_refused` (a captured deposit refused for a break or an exclusion). Neither carries `closesAt`; neither suppresses engagement. |
| case id | For both: `UUID.nameUUIDFromBytes("deposit-case/<paymentId>")`. A second open for the same payment replies the first. |
| `CasesView` row | the four new fields. |

## rewards: `FreeRoundsState`

| Addition | Notes |
|---|---|
| `providerSince: Option[Instant] = None` | Set by the fold of the existing `ProviderStatusRecorded` from its `at`; written only when the status word changes, so for `finished` it is the first sighting. |
| `BonusStatus.Finished` | a status word, playable. |
| `Clock.Provider`, `Clock.Payment` | timer names `provider-<reward>` (recurring, two minutes) and `payment-<reward>` (once, retried until paid). Not stored in the entity. |

No new event type.

## game-provider

| Type | Addition |
|---|---|
| `BonusStatus` | `Finished = "finished"`. |
| `Ticket.gameCategory` | now holds the kind of game (`slots`, `table`, `live_dealer`, `poker`, `sports`, `bingo`) or nothing. A ticket issued before this holds the catalogue's category and counts in full until its session ends. |
| `Round` | no new field: a credit-only round is tagged with the existing `TagFreeRounds`. |

## simulator / `provider-core`

`BonusBook.Instance.status`: `finished` at zero (was `used`). `BonusBook.Spend.all: Boolean = false`.

## players

No stored type changes. `Settings.trustTestAddress: Boolean` from the environment. The game
provider's recently-played write uses the list the player's own read serves.

## contract

`contract.http.CallerAddress` (pure). `Routes`: `service()` and `projectOrPaymentsOperator`
removed; `granted(route, inProject*)`; `serviceNamed(project, names, grantedRoute)`.
`casino-contract`'s version moves; every service builds against it.

## Settings and manifests

| Key | Where | Value |
|---|---|---|
| `GIGADAT_WEBHOOK_SOURCE_IPS` | `installation/overlays/*/settings.env`; `shared/payments/manifest.json` | CIDR list; empty turns the check off |
| `TRUST_TEST_ADDRESS` | `installation/overlays/dev-kind/settings.env` only | `true` | (renamed `TEST_INSTALLATION`; amended by spec 029, 2026-12-06, FR-019)
| `casino-trust-test-address` | derived by the tool; `contract/keys.md`; `modules/core/module.json` binds it to `CASINO_TRUST_TEST_IP_HEADER` on `players` | `true` or `false` |
| `PROVIDER_GAMES` | `shared/games/manifest.json` | service names of the games the house provider admits; empty |
| realm keys | `brands/_realm/eitheror-operators.json`, `casino-template.json` | research R14 |

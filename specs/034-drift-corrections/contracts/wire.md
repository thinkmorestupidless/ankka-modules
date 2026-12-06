# Wire: every route, field, setting and fact that changes

## Routes added

| Route | Served by | Admits | Body / answer |
|---|---|---|---|
| `POST /v1/casino/brands/{brand}/rg/deposit-cases` | responsible-gambling | `wallet` | `{playerId, paymentId, currency, amount, reason: over_limit\|cooling_off\|excluded, credited, period?, limit?, used?}` → `200 {caseId, type, status}`; a repeat for the payment answers the first |
| `GET /v1/casino/brands/{brand}/players/{playerId}/game-profile` | players | `game-provider` | `200 {defaultCurrency, country, dateOfBirth, registeredAt}`; `404 player_not_found` |
| `POST /v1/casino/brands/{brand}/players/{playerId}/recently-played` | players | `game-provider` | `{gameId}` → `204` |

## Routes whose answer changes

| Route | Change |
|---|---|
| cashier `POST …/abandon` (merchant, through ingest) | answers the open payment with `abandonedAt`; was `FAILED` with `player_abandoned` |
| the payment's read (merchant, through ingest; `openapi.player.json` and the SDK's generated shapes follow) | gains `abandonedAt`, `supersededStatus`, `supersededFailureCode`, `supersededFailureReason`, and `credit: "refused"` with `creditReason` when a captured deposit was not credited |
| capture (merchant, from psp-gateway) | a capture for a failed or expired payment is applied; was acknowledged and dropped |
| psp-gateway `POST /webhooks/gigadat` | finds its session by `?transaction=`, else `?transactionId=`; `403 forbidden` for a sender outside `GIGADAT_WEBHOOK_SOURCE_IPS` when it is set |
| `GET …/rg/{player}/may-deposit` | the `over_limit` answer gains `captured: credit\|refuse`; absent reads as `credit` |
| `GET`/`PUT …/rg/settings` | gain `capturedOverLimit`; `400 invalid_setting` for any other value |
| responsible gambling's case reads | gain `paymentId`, `amount`, `currency`, `credited`; types `deposit_limit` and `deposit_refused` |
| game-provider `…/bonuses` create, read, cancel | may answer status `finished` |
| the wallet's bet (from game-provider) | `gameType` and `category` are the kind of game or absent |
| players' deposit start → ingest's cashier create | the body gains `customerIp`, the player's address |
| every route in [callers.md](callers.md) | a brand service the route does not name is answered `403` |
| simulator `POST /test/free-spin` | the win is `free_credit`; a trailing `free_credit` 0.00 after a win; body gains `trailingZeroCredit` (default true), `batch`, `noDebit`; the answer gains `trailingCredit` |
| simulator operator API bonus envelope | instances are `{player, status}`; a spent one is `finished` |

## Routes that keep their path and change nothing else

game-provider's `NeighbourPaths.profile` moves from `…/players/{id}/profile` (an operator route,
unchanged) to `…/game-profile`.

## Facts

| Fact | Change |
|---|---|
| `payment.abandoned` (wallet, from merchant's outcome) | no longer published when a player abandons; still published for an old journal's `Failed(player_abandoned)` |
| `payment.captured` | published for a capture that supersedes a failure, as for any capture |
| `rg_case_opened` | published for the two new types, `trigger: system` |
| `round_settled` | a credit-only free round carries `freeRoundsGrant` (existing field) |

No fact is added and no version moves.

## Headers

`contract.http.CallerAddress` reads `x-forwarded-for` (last entry), `x-real-ip` (from the brand's
`player-site` or a local caller only) and `x-test-ip` (only when `CASINO_TRUST_TEST_IP_HEADER` is
true). The SDK's site server already forwards the visitor's address; its start-deposit row gains
`visitor: true`.

## Settings

See data-model.md, *Settings and manifests*.

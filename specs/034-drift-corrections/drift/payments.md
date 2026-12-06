# payments: drift since the pins

Pins: merchant and ingest `659c2d6b` (2026-10-16); psp-gateway `01371a54` (2026-10-19).
ORIGINAL paths are at `origin/main`. MODULES paths are relative to `ankka-modules/`.
36 commits classified: 13 PORT, 1 UNSURE, 5 PRESENT, 5 UI, 12 NA.

## PORT

### 1. Gigadat webhook: `?transaction=` and a source-address check (#852, d31dcc46d) — M
- ORIGINAL: `services/psp-gateway/internal/handler/gigadat.go`, `handler/sourceip.go`, `internal/config/config.go`
  (`GIGADAT_WEBHOOK_SOURCE_IPS`), spec 199. Gigadat sends `?transaction=<ref>`; the handler read
  `transactionId`, so every webhook missed its session and no deposit was credited. It now reads
  `transaction`, falling back to `transactionId`. Gigadat signs nothing, so a sender outside the
  configured CIDR list is refused `403` (not `200`, so Gigadat retries); an empty list disables the check;
  a malformed list stops the service starting. The `cookie` field is no longer treated as a possible token.
- MODULES: `services/psp-gateway/.../providers/gigadat/Gigadat.scala:252-257` reads only
  `raw.query.get("transactionId")`, so a real Gigadat webhook is acknowledged and dropped, for deposits
  and for payouts (`locatePayout` is `locate`). No source check anywhere (`grep SOURCE_IP|X-Real-IP` in
  `services/psp-gateway/src/main`: nothing). Spec 005 (`spec.md:630-632`) leaves Gigadat's authentication
  as an open product decision for Sheldon; the original has now decided it.
- Amends: spec 005 (and its Divergences entry). Recordings: retake Gigadat's webhook recordings (the
  query parameter changed; a 403 case is new).
- Depends on: payouts (007) for the payout webhook; ankka's ingress for the caller's address.

### 2. Abandon is not an outcome; a capture supersedes a failure (#817, e192ef5c6) — M
- ORIGINAL: `substrate/merchant-service/.../CashierRoutes.scala` (`handleAbandon`,
  `supersededOutcomeProps`, `retractSupersededOutcome`). Closing the modal only stamps `abandoned_at`; the
  payment stays open until the PSP answers or the expiry sweep closes it. A capture arriving on a
  `failed` or `expired` payment is applied: the wallet is credited, the old failure moves to
  `superseded_status`, `superseded_failure_code`, `superseded_failure_reason`, and the read returns
  `abandonedAt` and the `superseded*` fields.
- MODULES: `cashier/Commands.scala:147-156` fails the payment on abandon (`DepositWorkflow.fail` with
  `AbandonedCode`); `api/CaptureRoutes.scala:65` acknowledges a capture on a failed or expired payment and
  changes nothing; `deposits/DepositWorkflow.scala:147-149` takes a capture only while open, and the
  workflow has ended at `Failed`/`Expired`. So a provider capture seconds after the player closes the
  page is lost money for the player. The SDK still sends the abandon (`sdk/player/src/core/deposit.ts:217`),
  as the original's page does.
- Amends: spec 004 (FR-019, FR-024, the "failure that won the race is final" edge case). New read
  fields, so the payment-read and abandon recordings are retaken. The `payment failed` fact must not be
  published on abandon (engagement sends "deposit failed" from it).

### 3. A rejected initiate leaves a FAILED payment for operators (#832, 7a2150d19) — M
- ORIGINAL: `CashierRoutes.scala` (`HppInitiateFailure`, `storePayment(... PaymentStatus.Failed ...)`),
  `CashierAdminRoutes.scala` (`GET /v1/payments/cashier/{paymentId}/psp-error`). The payment is stored
  `failed` with `failure_code: initiate_rejected`, no expiry, no `payment.failed` event; the PSP's own
  body (up to 4000 chars) and status are kept for operators only and never served on the player's read.
- MODULES: `deposits/DepositWorkflow.scala:185-195` ends `Refused` without calling `Payment.initiate`;
  the gateway's detail goes to the log only (`:188`). The backoffice list has no row for the attempt.
- Amends: spec 004 (FR-029c says "record no payment" for bounds; the provider-refusal case needs its
  own rule) and spec 030 (a detail panel). New route and new list rows: recordings retaken for the
  submit refusal and the list.

### 4. Cozeni overpayment credited up to the deposit limit; held surplus queue (#813, 6014bf712) — L
- ORIGINAL: `CashierRoutes.scala` (`capOverpaymentToDepositLimit`, settlement variance),
  `CashierAdminRoutes.scala` (`heldSurplusAmount`, `surplusRefundStatus`, `?surplusRefund=any|pending|refunded`,
  `surplusRefundCounts`, `POST /v1/payments/cashier/{id}/surplus-refund` with `reference`/`note`, roles
  operator minus `resource_viewer`, `409 no_held_surplus` / `already_refunded`). An overpayment credits
  `receivedConvertAmount` (validated as the underpayment is, minus the ceiling), capped at the player's
  remaining deposit-limit headroom asked again at capture, failing closed; the remainder is
  `held_surplus_amount`, `pending` until an operator records the refund.
- MODULES: `payments/Variance.scala:38-41` credits the invoice on an overpayment and only records the
  surplus (the pin's behaviour). No held surplus, no refund state, no route.
- Amends: spec 004 (FR-026) and spec 030 (queue and refund form). Capture and list recordings retaken.
- Depends on: responsible-gambling (010) for the headroom at capture (merchant does not call it today;
  the pre-PSP check lives in `players`), and the wallet's credit amount.

### 5. Digitarium: customer, billing address, phone format (#729 4e27cb141, #731 ee77ef0ac) — S
- ORIGINAL: `services/psp-gateway/internal/digitarium/adapter.go`. `customer` (referenceId, names,
  email, phone, ip) and `billingAddress` (line, city, ISO alpha-2 country, postcode, state) are always
  sent, each empty field omitted; phone is `"<cc> <national>"` via libphonenumber, omitted if it will not
  parse; request logged without the player's details, `rejectedValue` redacted in the answer's log.
- MODULES: `providers/digitarium/Digitarium.scala:46-54` sends neither ("G2Pay takes no customer fields
  here"), which production G2Pay refuses. `Customer` already carries every field needed.
- Amends: spec 005. Needs a phone-number library or the players service's normalised E.164 split.
  Digitarium initiate recording retaken.
- Related gap, older than the pin: `services/merchant/.../terminals/catalogue/Catalogue.scala` has no
  `DIGITARIUM` gateway at all (the original had `CARD_VISA`/`CARD_MASTERCARD` at `659c2d6b`).

### 6. Unity Finance: wallet payer fields, phone without `+`, BLIK (#735 a37840ddb, #829 a77f156c4, #849 bd76fbeb4) — S
- ORIGINAL: `services/psp-gateway/internal/unityfinance/adapter.go` (`requiresWalletPayerFields`,
  `ufPhone`, `"BLIK" -> "blik"`, `requiresPayerName` includes BLIK); `MerchantRoutes.scala` catalogue
  entry `BLIK` (`signKey`, `checkoutId.BLIK`, category "Local Payment").
- MODULES: `providers/unityfinance/UnityFinance.scala:62-84,120-134`: Apple Pay and Google Pay get email
  only; phone is sent as stored (a 15-digit E.164 number is 16 characters and refused); no BLIK in
  `methodCode`, in `providers/Catalogue.scala:57-58` or in merchant's `Catalogue.scala:43-61`.
  `sdk/player/src/core/schemes.ts:164` lacks BLIK in `identitySchemes` (the original's page added it).
- Amends: specs 005, 004, 027. Unity Finance invoice recordings retaken.
- Depends on: players (008) for #829's server-side phone normalisation (`PhoneNumber.normalise`,
  `400 invalid_phone`), which is theirs to classify.

### 7. EuPaymentz: ISO state code; PayID and Interac schemes (#833 103551873, #831 f60c8fac8) — S
- ORIGINAL: `services/psp-gateway/internal/eupaymentz/billing_state.go` (CA/US/AU names to ISO 3166-2
  codes, a code accepted in any case, anything else a `PlayerError`; elsewhere a 2-3 character value
  upper-cased, else `NA`); `MerchantRoutes.scala` EUPAYMENTZ schemes `PAY_ID` and `INTERAC`.
- MODULES: `providers/eupaymentz/EuPaymentz.scala:73` sends the stored state or `NA`;
  merchant `Catalogue.scala:69-72` lists VISA and MASTERCARD only. `Initiation.Refused("player_error", …)`
  already reaches the player as `PAYMENT_REJECTED`. The SDK already treats `PAY_ID` and `INTERAC` as
  contact schemes (`schemes.ts:162`).
- Amends: specs 005, 004. EuPaymentz initiate recording retaken.

### 8. BounceMoney method-specific schemes (#851, 557c9674d) — S
- ORIGINAL: `services/psp-gateway/internal/bouncemoney/adapter.go` (`pinnedPaymentMethodIds`,
  `paymentMethodIdFor`), `MerchantRoutes.scala` (`ONRAMP_SEPA`, `ONRAMP_PAYPAL`, `ONRAMP_INTERAC`,
  `ONRAMP_PAYID`; optional `paymentMethodId` on `ONRAMP_VISA`), spec 206 FR-033.
- MODULES: `providers/bouncemoney/BounceMoney.scala:97` takes `paymentMethodId` from the credential only
  and ignores `charge.method`; merchant `Catalogue.scala:77-80` has `ONRAMP_VISA` only, without the
  optional property.
- Amends: specs 005, 004. BounceMoney session recording retaken.

### 9. Method on the backoffice payments list (#844, 746285885) — S
- ORIGINAL: `CashierAdminRoutes.scala` row gains `scheme`.
- MODULES: `api/BackofficeRoutes.scala:52-55` `rowJson` omits `scheme` (`PaymentRow` holds it); the
  backoffice list (`services/backoffice/src/web/areas/payments/deposits.tsx`) shows it only on the detail.
- Amends: specs 004, 030. List recording retaken.

## UNSURE

### Operator-set deposit preset amounts (#838, e1ace1578)
- ORIGINAL: `substrate/casino-service/.../BrandConfigRoutes.scala` (`deposit_presets_{CCY}`, operator
  `PUT /v1/casino/brands/{brandId}/deposit-config`, public brand config returns `depositConstraints` with
  `presets`), spec 263.
- MODULES: presets and the bounds that trim them are the site's own code
  (`sdk/player/src/site.ts:22-25`, spec 027 FR-013, `data-model.md:122`); the SDK was ported after #838
  (it carries `resolvePresetAmounts`). No operator setting, and no route serving the merchant's deposit
  bounds to a player, so a site's presets can sit outside the operator's bounds until the submit refuses.
- Settles it: a product decision (Sheldon) on whether operators set presets and whether the player
  site reads the sub-brand's bounds. If yes: S in merchant or players plus a backoffice field.

## Notable PRESENT

- #765 RG before the PSP: `services/players/.../api/DepositRoutes.scala:47-61` asks kyc, the wallet's
  sums and responsible-gambling's `may-deposit` before `ingest`, and answers `503` when any is silent.
  The gate is in `players`, not `merchant`; a caller holding a merchant key reaches the cashier without it.
- #772 Long cents: `services/merchant/.../cashier/Commands.scala:37-45`, `routing/Evaluator.scala:34-36`,
  `services/ingest/.../shape/Fields.scala:37-42`.
- #823 routing country: `players/.../DepositRoutes.scala:71` sends the profile's country (else the one
  registration found); `routing/Evaluator.scala:55` compares `IN` ignoring case.
- #815 deposit min/max: `deposits/DepositBounds.scala`, `DepositWorkflow.scala:166-172`, spec 004
  FR-029c (per sub-brand, method and currency; `403 DEPOSIT_BELOW_MINIMUM` / `DEPOSIT_ABOVE_MAXIMUM`).
  Checked at submit, not at session creation. `sdk/player/src/codes.ts` does not list either code.
- #926 (psp-gateway part): `services/psp-gateway/.../api/PspEndpoint.scala:11-26` admits `merchant` and
  `payouts` by identity; there is no simulator.
- #822, #735 UI and #829 UI: `sdk/player/src/core/schemes.ts` (province codes, payer schemes, `composePhone`).

## NA worth a line

- #820 history cap: `routing/RoutingTree.scala:100` keeps every version in the entity's state without
  bound. Not Artery's limit, but the state grows per deploy.
- #769: merchant refuses the turnover fields (`api/HierarchyEndpoints.scala:122-123`, spec 002 FR-004a).

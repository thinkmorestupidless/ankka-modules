# Drift: kyc-players

Pin `a78decf1` (2026-10-26) for both services. ORIGINAL read at `origin/main`; MODULES at its working tree.
52 commits classified (`kyc-players.tsv`): 25 PORT, 10 PRESENT, 9 UI, 8 NA, 0 UNSURE.

`services/kyc/` is still the pin's KYC: five reject reasons, a review is final, no `awaiting_deposit`,
no journey, a list queue. None of the late-November rework (original specs 260, 264, 265 and #853 to
#880) is in it. The 25 PORT commits are nine features.

Original paths below are under `substrate/casino-service/src/main/scala/io/eitheror/casino/` unless
they start elsewhere. MODULES paths are under `services/kyc/src/main/scala/io/eitheror/casino/kyc/`
or `services/players/src/main/scala/io/eitheror/casino/players/` unless they start elsewhere.

## PORT

### 1. Derivation rule changes (#866, #873, #874, and the rollup half of #875 and #762)

- **Original**: `tl/runtime/capabilities/kyc_status_rollup/rollup.go`, `handler.go`, `types.go`.
  - #866: in automatic mode, documents approved and the profile completed or changed after the last
    document event gives `pending`, for a never-verified player too. It used to verify at once.
  - #873/#874: in manual mode a verified account is demoted to `rejected` when a single-slot latest
    document (or the newest `other` with a replacement asked for) was rejected after `kycVerifiedAt`
    (`rejectedSinceVerified`). A rejection already on file when the agent verified does not count.
  - #875: a rejected `other` rejects the account only when `needsReplacement` and while it is the
    newest `other`.
  - #762: `awaiting_deposit` documents are transparent (neither pending nor rejected); a required
    `payment_method` parked there counts as met in automatic mode; a player whose only documents are
    `awaiting_deposit` is `unverified`.
- **MODULES**: `record/Rollup.scala` is a port of the pin's `rollup.go`/`handler.go`. `derive` verifies
  a never-verified player on a profile trigger (`awaitingReviewOfProfileChange` requires `verifiedAt`);
  the manual branch moves only the ready time; `status` never lets an `other` reject.
- **Amends**: spec 009 (FR-012 to FR-018). **Size**: S for #866/#873/#874 alone; the `other` and
  `awaiting_deposit` rules need features 4 and 3 first.
- **Recordings**: no wire shape changes, but `TestScenario28_KYCReview_RejectedOtherDoesNotRejectAccount`
  and the automatic-mode recordings should be retaken; `RollupSuite` holds the original's tests, which
  changed.

### 2. Reject reasons, the note, and reversing a decision (#752, #862, #861 note, #868, #875; UI #870)

- **Original**: `BackofficePlayerRoutes.scala` `validRejectionReasonCodes` (23 codes; `address_mismatch`
  and `invalid_document` are gone, `no_deposit_made` added by #752), `applyRejection` (`note`, at most
  `MaxRejectNoteLength`, required with `other` or 400 `rejection_note_required`, never shown to the
  player; `needsReplacement` on an `other`), `applyRejectionUndo`/`applyApprovalUndo` and the routes
  `kyc/documents/{key}/undo-rejection` and `undo-approval` (#868): only the newest document of its
  category, any `other`; refusals `document_not_rejected`, `document_not_approved`,
  `document_superseded`; the undone decision kept as `undoneReject*`/`undoneApproval*` for agents.
  Player texts per code are in `tools/casino-player-frontend-next/src/i18n/uiStrings.ts`.
- **MODULES**: `record/Model.scala:83` `ReasonCode` has five; `record/KycRecord.scala` `review` refuses
  `document_already_reviewed`; `Review` has no note and no replacement flag;
  `services/backoffice/src/web/areas/identity/kyc.ts:79` lists the five.
- **Amends**: spec 009 (FR-010, FR-011), spec 030 (identity screens). **Size**: M (S for the codes and
  note, S to M for reversal with its event and decision-history entry).
- **Recordings**: retake `RejectWithKnownReasonCode`, `RejectWithUnknownReasonCodeRefused`,
  `ApprovePendingDocumentSecondReviewRefused`; add ones for the undo routes. The migration (spec 019)
  must accept the two retired codes on old documents.

### 3. `awaiting_deposit` payment-method documents (#762 second half; original spec 260)

- **Original**: `BackofficePlayerRoutes.scala` (upload sets `reviewStatus: awaiting_deposit` for a
  `payment_method` before the first deposit; `move-to-review`, 409 `not_awaiting_deposit`; out of the
  awaiting queue; an operator's own upload is always `pending`),
  `tl/runtime/capabilities/payment_method_deposit_unblock/`,
  `starter-packs/casino/functions/payment-method-deposit-unblock/` (flip to `pending` on first deposit
  or no-deposit bonus), `AwaitingDepositMigration.scala`, CRM event `kyc_awaiting_deposit`.
- **MODULES**: a document is awaiting review or reviewed (`Document.review`); `consumers/DepositsConsumer.scala`
  counts deposits but nothing depends on the first one; no `move-to-review` route although
  `specs/030-backoffice/parity.md:102` lists it as kept.
- **Amends**: spec 009; spec 014 for the CRM event. **Size**: M.
- **Recordings**: new document status on the wire; retake the document scenarios, add pre-deposit ones.
- **Depends on**: rewards (a fact for a no-deposit bonus granted), engagement.

### 4. Address change (#762 first half, #863, #876; original spec 260)

- **Original**: `PlayerAddressChange.scala` (one policy for the player's `PATCH .../address`, the generic
  profile `PATCH` and the back office `PATCH`: `NoChange`, `FirstEntry` when only blanks are filled,
  `Changed` for a real move, which stores `address_changed_at` and `address_previous_*`, resets an
  approved `proof_of_address` to unreviewed and emits `address_changed`); `PlayerRoutes.scala`,
  `PlayerProfileRoutes.scala` (address removed from `LockOnceProfileFields`; profile read carries
  `addressChangedAt` and the previous address).
- **MODULES**: `player/Profile.scala` `lockOnce` still holds `addressLine1`, `city`, `stateProv`,
  `postalCode`, so a player's change is dropped; no previous-address snapshot; `kyc`
  `consumers/ProfileConsumer.scala` only passes `requiredChanged`, and nothing can return a reviewed
  document to awaiting review.
- **Amends**: spec 008 (FR-024), spec 009, the contract's `player_profile_updated` (a move against a
  first entry). **Size**: M.
- **Recordings**: new route and new profile fields; retake the profile recordings (`a locked date of
  birth is unchanged by an edit…`) and add address-change ones.

### 5. The verification journey (#864, #865, #872, #880, #809, #853, #871)

- **Original**: `KycJourney.scala` (381 lines, pure, computed on read: `stage` of `start`, `attention`,
  `in_review`, `all_provided`, `profile`, `final_check`, `almost_there`, `verified`; `turn`, `turnSince`,
  `waitingForPlayer`, `steps` with `state`, `reason`, `counted`, `nextStep`, `stepsDone/Total/Received`,
  `onRequest`, `lastPlayerAction`, `playerResponded`, `bankingTab`, `canAddBankAccount`, `celebrate`),
  `KycIdentityGate.scala`, served by `PlayerProfileRoutes.scala`, the GraphQL schema and the back
  office; `PayoutDestinationRoutes.scala` refuses a new bank account `KYC_NOT_VERIFIED` (#865);
  `celebration-seen` route and `kyc_status_rollup/push.go` (#871). Specs 265 and ticket 1amh1wahn5r.
- **MODULES**: `api/Render.scala` `documents` answers status, mode, categories and
  `missingProfileFields`; no stage, no turn, no steps. The record lacks the inputs for
  `lastPlayerAction` beyond `profile.changedAt` and upload times, which it has.
- **Amends**: spec 009 (User Story 1, reads); spec 027 lists KYC documents and account pages as not
  carried, so the SDK and player site have no screen for it yet. **Size**: L (the computation is M once
  features 1 to 4 exist; it reads all of them).
- **Recordings**: a new block on the player and operator reads; retake those.
- **Depends on**: payouts (the add-bank-account refusal), engagement (the push), spec 027's later slice.

### 6. Review queue (#869, #861 exclusions; original spec 264)

- **Original**: `KycReviewQueue.scala`, `BackofficeKycReviewRoutes.scala`: `GET kyc-review/queues`
  (docs, final with `total` and `available`; counts `waiting`, `detailsUpdated`),
  `POST kyc-review/{queue}/next` (claims the longest-waiting player nobody holds; `exclude`, `skipped`,
  `peek`; reasons `empty`, `busy`, `all_open_by_others`), `GET kyc-review/players/{id}` (bundle:
  profile, checks, documents without links, journey, viewers). #861: work lists leave out suspended,
  self-excluded, closed, RG-flagged and test accounts.
- **MODULES**: `queue/KycQueue.scala` lists by filter, oldest first (so #734 is present), with counts
  and pages; no claim, no bundle, and a row knows nothing of the account's status.
- **Amends**: spec 009 (FR-035), spec 030. **Size**: L.
- **Depends on**: feature 5 (membership is the journey), feature 8 (the claim is a presence entry),
  players and responsible-gambling for the exclusions and the duplicate checks.

### 7. Pending-withdrawal warning on rejection (#878)

- **Original**: `BackofficePlayerRoutes.scala` `GET .../kyc/pending-withdrawal` and `pendingWithdrawalOf`;
  back office `DocumentDecisions.tsx`, `ReplacementQuestion.tsx`.
- **MODULES**: `services/backoffice/src/web/areas/players/identity.tsx` rejects without it; the data is
  payouts'. **Amends**: spec 030. **Size**: S. **Depends on**: payouts' operator read of a player's
  requests.

### 8. Agents with a player open (#857)

- **Original**: `AgentViewingRegistry.scala`, `BackofficeAgentViewingRoutes.scala`
  (`PUT`/`DELETE viewing/{player}`, `GET viewing`; in memory, 30 s expiry, one entry per operator).
- **MODULES**: nothing in `services/backoffice/` or `services/backoffice-state/`.
- **Amends**: spec 030. **Size**: M (needs a store that survives more than one instance). Prerequisite
  of feature 6.

### 9. Players, small

- **#787 caller address**: `ClientIp.scala` trusts `X-Test-IP` only under `CASINO_TRUST_TEST_IP_HEADER`,
  then `X-Real-IP`, then the last `X-Forwarded-For` entry. MODULES `clients/Geo.scala:28` takes
  `x-test-ip` first and the first XFF entry (used by registration, sign-in and the country read).
  `sdk/player/src/server/context.ts` already forwards the last entry. Spec 008; **S**; the recording
  `a registration keeps the network address…` stays valid.
- **#807 phone at registration**: `PlayerRoutes.scala` stores the trimmed `phone`. MODULES
  `api/RegistrationRoutes.scala:155` drops it, though `player_registered` has a telephone field.
  Spec 008; **S**; one recording to add.
- **#890 realm events**: `substrate/substrate-iam/src/main/resources/keycloak-realms/casino-template.json`
  gains `eventsExpiration: 7776000`. MODULES `brands/_realm/casino-template.json` has none. Spec 001; **S**.
- **#841 language to Customer.io**: `CrmService.scala` sends the player's language with verification
  emails. MODULES `players` stores and publishes the language, but `engagement` sends none
  (`profile/Attributes.scala:10`, `send/Send.scala:233`). Spec 014; **S**; belongs to the engagement
  area. The player site picks the language from the kept choice then the browser, without the
  original's country fallback (DE, FR).

## Notable PRESENT

- **#730 duplicate detection**: `players/registration/LookupTokens.scala` (email variant, address
  rate), `DuplicateRules.scala` (strong and weak).
- **#741, #759 devices**: `players/player/Devices.scala` carries the original's parser with #759's
  tokens; `GET players/{p}/devices` (spec 030 P8). The shape differs: per device, not a 30-day OS share.
- **#754 manager tags**: `players/api/Endpoints.scala:259-264`, `OperatorStatusRoutes.setManagerTags`
  (spec 030 P7), a note written per tag added or removed.
- **#757 games panel**: `GET players/{p}/games` (spec 030 P9), `services/backoffice/src/web/areas/players/games.tsx`.
  Deliberately simpler than original spec 259: no game types, sessions, 30-day window or top wins.
- **#734 oldest-first queues**: `kyc/queue/KycQueue.scala`.
- **#867 and #926 document view**: kyc K5 streams the record's own object under `identity.review`.
- **#926 tokens**: `players/realm/Tokens.scala` signs links and stores nothing.
- **#834 registration bonus code**: `players/facts/Facts.scala:48`, `facts/Consumers.scala:107`.
- **#747**: `sdk/player/src/server/context.ts` forwards the user agent.

## UI only

#870 (back office, needed with feature 2). #877, #879, #881, #882 are My Account KYC copy and
behaviour, which spec 027 does not carry. #736, #750, #781, #803 are the original site's locale
handling; `services/player-site/` has `en` and `fr` only.

# Feature Specification: Drift corrections, money and security

**Feature Branch**: `034-drift-corrections`

**Created**: 2026-12-04

**Status**: Draft

**Input**: User description: "Production drift corrections: the money and security defects found by comparing the modules with the original (eitheror-platform) at origin/main 3eac7e33a on 2026-12-04. The first of several drift specs; it carries only corrections that would mishandle money or security if a brand went live, not the feature bundles, which get specs of their own. Evidence: the per-commit drift analysis copied into `drift/`. Ten corrections: the caller's address; service routes name their callers; Gigadat's webhook; abandon and late capture; a deposit captured over a limit; the contribution category; a credit with no debit in a free-rounds session; an interrupted free-rounds finalisation; free rounds the provider reports finished; the operators' realm and the retired email-change routes."

## Why

The services here were ported from the original at seven commits between 2026-10-09 and 2026-11-06.
The original has since had 237 commits. `drift/` classifies them against this repository, one area
per file. Most of what it finds is features the original gained, and each of those is a spec of its
own. This spec takes the other kind: places where a brand run on these modules today would lose a
player's money, pay money it does not owe, count wagering wrongly, or admit a caller it should
refuse. The original has closed every one of them (constitution I).

Two were found by reading this repository's code and have no commit of the original's behind them
in this form: a service route admits any service of the brand's project (the decision of
2026-12-04 is that it names its callers), and an interrupted free-rounds finalisation is never
paid.

The findings in `drift/` are an agent's reading of both codebases. Two are verified by hand (the
caller's address, the service routes). The plan's research verifies each of the others against the
code before it is built, and restates or drops any that does not hold.

## Clarifications

### Session 2026-12-04

- Q: A provider has already captured a deposit that exceeds the room in the player's deposit
  limit. What happens when the capture reaches the wallet? → A: It is the brand's setting, since it
  depends on the operator's appetite for risk and their regulator's rules: credit and open a case,
  or refuse and open a case. Never refuse alone, which leaves the payment hanging at the provider
  with no one knowing until the player complains (Trevor; FR-004).
- Q: A provider captures a deposit for a player on a break or self-excluded. Does the brand's
  setting cover it? → A: No. It is always refused, whatever the setting, and a case is always
  opened naming the payment, so an operator refunds it at the provider (FR-017).
- Q: A real-money installation has Gigadat enabled and no source addresses. Start with the check
  off, as the original? → A: No: it is not ready for real money until they are set (FR-013).
- Q: Do the four proposed glossary terms stand (caller's address, source addresses, deposit
  captured over a limit, kind of game)? → A: All four, as proposed.
- Q: A capture after a failure or an expiry needs the deposit's workflow to take a command after it
  has ended; ankka 0.18 allows that but does not document or test it. Rely on it? → A: No. A failed
  or expired deposit's workflow pauses and never ends, so a late capture is an ordinary command
  (research R2).
- Q: eitheror's own games and the simulator's carry the categories `slots`, `table` and `pools`,
  which the original's table does not hold. → A: A category that is already a kind maps to itself;
  `pools` maps to none and counts in full (FR-010).
- Q: The game provider reads a player's profile from `players` on a route that refuses it. Fix it
  here? → A: Investigate, and fix here if it touches money or stops free rounds being created. It
  does: the provider's profile read is answered an error (FR-018).
- Q: Do service routes go on admitting any service of the project? → A: No. Services name their
  callers or otherwise restrict access (Trevor, 2026-12-04; FR-011).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Money a provider has taken reaches the player (Priority: P1)

A player starts a deposit and pays. Whatever the player does with the page meanwhile, and whatever
name the provider gives its reference, the payment the provider confirms is credited.

**Why this priority**: Each case below is a provider holding a player's money with no credit in the
wallet, found only when the player complains.

**Independent Test**: Start a deposit, close the page, then deliver the provider's capture: the
wallet is credited once. Deliver Gigadat's webhook in the form Gigadat sends it: the deposit is
captured.

**Acceptance Scenarios**:

- changed `features/payments/deposits.feature`: a player abandoning the session with its cashier ticket leaves the payment open with the time it was abandoned
- added `features/payments/deposits.feature`: a capture for an abandoned payment captures it and confirms the deposit to the wallet once
- added `features/payments/deposits.feature`: a capture for a failed or expired payment captures it, confirms the deposit once and keeps the outcome it superseded
- added `features/payments/deposits.feature`: an abandoned payment whose payment provider never answers expires at its deadline
- added `features/payments/providers.feature`: a webhook naming its reference under either name the payment provider uses finds its provider session
- added `features/payments/withdrawal-payments.feature`: a webhook naming a withdrawal payment's reference as transaction tells the brand its outcome once
- added `features/responsible-gambling/deposits.feature`: a captured deposit over the deposit limit on a brand that credits it is credited and opens a deposit limit case
- added `features/responsible-gambling/deposits.feature`: a captured deposit over the deposit limit on a brand that refuses it is not credited and opens a deposit limit case
- added `features/responsible-gambling/deposits.feature`: a brand that has chosen neither credits a captured deposit over the deposit limit and opens the case
- added `features/responsible-gambling/deposits.feature`: the same captured deposit over the deposit limit arriving again credits nothing more and opens no second case
- changed `features/responsible-gambling/deposits.feature`: a deposit refused for a limit is recorded captured and not credited, and the player is told the remaining allowance
- added `features/responsible-gambling/deposits.feature`: a captured deposit for a player on a break or self-excluded is not credited whatever the brand chose, and opens a case naming the payment
- added `features/backoffice/configuration.feature`: an operator chooses whether the brand credits or refuses a deposit captured over a limit, and the choice is audited

---

### User Story 2 - Free rounds pay what they owe, once, and nothing more (Priority: P1)

A player is given free rounds, plays them, and is paid their winnings as the reward says: when the
rounds are done, not at the reward's expiry, and never as real money that skips the reward.

**Why this priority**: Three defects here each move real money the wrong way: winnings paid as
real balance outside the reward, winnings held until expiry, and winnings never paid.

**Independent Test**: Against the simulator, play free rounds in each of the provider's shapes (a
round per spin, a batch as one round, a win with no bet) and interrupt the finalisation: the
player's winnings arrive once, in the place the reward names.

**Acceptance Scenarios**:

- added `features/game-provider/rounds.feature`: a credit with no debit in its round, in a game session opened with free rounds, is counted to the free rounds and credits no real balance
- changed `features/game-provider/free-rounds.feature`: free rounds asked for a player known to the game provider are created under the reward's id and their status reported back
- added `features/game-provider/free-rounds.feature`: free rounds the game provider reports finished are read as finished
- added `features/rewards/free-rounds.feature`: free rounds the game provider reports finished stay live and are not cancelled
- added `features/rewards/free-rounds.feature`: free rounds nothing was played on are not asked about at the game provider and expire unused
- added `features/game-provider/reads.feature`: a player profile read is answered from the brand's player records, which admit the game provider alone
- added `features/players/games-played.feature`: a game the game provider reports launched is listed as recently played
- added `features/rewards/free-rounds.feature`: free rounds partly played that the game provider has reported finished for five minutes are paid in full and completed before their expiry
- added `features/rewards/free-rounds.feature`: free rounds the game provider reported finished less than five minutes ago stay live
- added `features/rewards/free-rounds.feature`: a batch of free rounds the game provider reports as one round is paid in full once the game provider reports it finished
- added `features/rewards/free-rounds.feature`: free rounds completed at their expiry whose payment did not start are paid once when their clock next runs
- added `features/rewards/free-rounds.feature`: free rounds already paid are paid nothing more when their clock runs again
- changed `features/simulator/catalogue-and-free-rounds.feature`: a free round spent by a player with an active instance sends a free debit of zero, a free credit of the win and a trailing free credit of zero, and decrements the instance
- added `features/simulator/catalogue-and-free-rounds.feature`: a batch of free rounds spent as one round sends one round for the whole instance and marks it finished
- added `features/simulator/catalogue-and-free-rounds.feature`: a free round's win sent with no debit sends a credit alone on a new round

---

### User Story 3 - A bet counts toward wagering at the brand's rate for its game (Priority: P1)

A brand sets how much each kind of game counts toward wagering. A bet on a table game counts at the
table rate.

**Why this priority**: Today every bet counts in full whatever the brand set, so a bonus converts
sooner than the brand allows: money paid that is not owed.

**Independent Test**: Set the table rate to 10%, launch a game the provider lists under a table
category, bet 100: wagering moves by 10.

**Acceptance Scenarios**:

- added `features/game-provider/rounds.feature`: a bet is sent to the wallet with the kind of game the brand sets a contribution rate for
- added `features/game-provider/rounds.feature`: a bet on a game whose category maps to no kind is sent with no kind and counts in full
- added `features/game-provider/rounds.feature`: every category the game provider lists maps to one kind a brand sets a contribution rate for, or to none
- added `features/game-provider/rounds.feature`: a game whose category is itself a kind is sent with that kind

---

### User Story 4 - A service route admits the callers it names and no other (Priority: P1)

A route one service serves another admits the services that call it. Any other service of the
brand's project, among them the two that face the internet, is refused.

**Why this priority**: The wallet's money routes today admit every service in the project. A fault
in the backoffice's or the player site's server would be a fault in the ledger.

**Independent Test**: From a service a route does not name, call the route inside the brand's
project: refused. From each service it names: admitted as before.

**Acceptance Scenarios**:

- added `features/brands/access.feature`: one part of a brand is refused by a part that does not name it
- added `features/brands/access.feature`: a part of a brand that faces the internet is refused the wallet's service routes with no sign-in
- added `features/brands/access.feature`: no service route admits a caller for being part of the brand alone
- added `features/brands/access.feature`: a service route nothing calls admits no part of the brand

---

### User Story 5 - A caller cannot choose where it appears to call from (Priority: P1)

Where a player registers and signs in from decides what they may do. That place is the address the
platform's edge saw, not one the caller wrote into the request. A provider that signs nothing is
believed only from its own addresses.

**Why this priority**: A player in a refused country registers by sending a header. Anyone who can
reach the webhook can tell the brand Gigadat paid.

**Independent Test**: Register with a header naming an address in an allowed country from an
address in a refused one: refused. Post Gigadat's webhook from an address outside its list:
refused, and the payment does not move.

**Acceptance Scenarios**:

- added `features/players/caller-address.feature`: a test address sent to an installation that takes real money is ignored
- added `features/players/caller-address.feature`: a test address sent to an installation marked for tests is the caller's address
- added `features/players/caller-address.feature`: a request forwarded through several hops is read at the entry the platform's edge added
- added `features/players/caller-address.feature`: a forged forwarded address does not change the country a player is judged by
- added `features/payments/cashier.feature`: a deposit's customer address is the address the platform's edge saw, whatever the request's headers claim
- added `features/players/deposit-start.feature`: a deposit started from the player site carries the player's own address to the payment provider
- added `features/players/caller-address.feature`: an address the player site states is believed, and the same statement from any other caller is not
- added `features/brands/manifest.feature`: an installation marked for tests is refused a brand marked for real money
- added `features/attribution/landing.feature`: a click's address is the one the platform's edge saw, whatever the request claims
- added `features/payments/providers.feature`: a webhook from outside a payment provider's configured source addresses is refused so that it is sent again, and moves nothing
- added `features/payments/providers.feature`: a webhook from inside a payment provider's configured source addresses is applied
- added `features/payments/providers.feature`: a webhook of a payment provider with no source addresses configured is admitted from any address
- changed `features/brands/manifest.feature`: a brand marked for real money is refused on an installation that is not fit for it

---

### User Story 6 - The operators' realm locks out a guesser (Priority: P2)

Someone guessing an operator's password is locked out after a few tries, and the realm keeps its
sign-in events for ninety days.

**Why this priority**: Configuration, with no money path of its own; the original's change
followed an attack on a realm on 2026-12-01.

**Independent Test**: Read the realm a new installation is given: the lockout and the events'
retention are set.

**Acceptance Scenarios**:

- added `features/brands/access.feature`: an operators' realm refuses further sign-ins after repeated failures and keeps its record of sign-ins for ninety days
- added `features/brands/access.feature`: a brand's player realm keeps its record of sign-ins for ninety days
- added `features/brands/access.feature`: a realm that already exists is brought to the same settings when its brand is next applied, and a second time changes nothing

---

### Edge Cases

- A capture arrives for an abandoned, failed or expired payment twice: the second is a repeat and
  returns the first outcome (constitution II).
- A failure arrives after a capture: the capture stands; a capture supersedes a failure, never the
  reverse.
- A payment refunded or charged back, then "captured" again: not superseded; only failed and
  expired are.
- Gigadat's source addresses are not configured: the check is off, as in the original, and a
  real-money brand is refused on that installation (FR-013).
- The installation's edge sits behind another hop that the edge sees as the sender (a load
  balancer): the last forwarded entry is then that hop's, not the sender's. This is checked on the
  installation with one request before any source address is configured or a real-money brand is
  applied (quickstart), and corrected in the platform's edge, not by a longer rule here.
- Gigadat's source addresses are malformed: the gateway does not start.
- The provider reports free rounds finished and a round settles a moment later: the five minutes
  let it land first; a round that settles after finalisation is still paid as spec 011 FR-024 says.
- The provider reports finished for a reward nothing was played on: the reward is not asked about,
  and expires unused at its expiry.
- A free-rounds session's win with no bet arrives when the session's reward has already been
  finalised: it is paid as a late round, to the place the reward names.
- A service is added that calls an existing service route: the route refuses it until the route
  names it, and the check of FR-011 fails the build that forgets.
- The simulator and the test kits call service routes as a local caller: admitted as now, outside a
  cluster only.

## Requirements *(mandatory)*

### Functional Requirements

**Deposits (amends specs 004, 005, 002, 010)**

- **FR-001**: Abandoning a deposit MUST record when it was abandoned and MUST NOT end the payment.
  Nothing is published for it: no outcome reaches the brand. The payment stays open until its
  provider answers or its expiry passes.
- **FR-002**: A capture for a payment that failed or expired MUST be applied: the wallet is
  credited under the payment's key, the payment becomes captured, and the failure it replaces is
  kept on the payment (its status, code and reason) and returned by the payment's read with the
  time it was abandoned. A capture MUST NOT supersede any other ended state.
- **FR-003**: Gigadat's webhook MUST find its payment or payout by the `transaction` query
  parameter, and by `transactionId` when `transaction` is absent.
- **FR-004**: A deposit a provider has captured that exceeds the room in the player's deposit limit
  MUST always open a responsible-gambling case of kind deposit limit, opened by the system, open
  for an operator's review, naming the player, the payment, the amount and the limit breached. What happens to the
  money is the brand's setting, one of two: *credit* (the wallet is credited; the default, and the
  original's behaviour) or *refuse* (the wallet is not credited; the payment stays captured and reads as not credited,
  with the reason, for an operator to refund at the provider). There is no setting that refuses without a case. The
  setting is changed by an operator holding the brand's configuration permission, in the
  backoffice, and each change is audited. One capture opens one case, however often it is
  delivered. The automatic refund at the provider that specs 004 (FR-021) and 010 (FR-013) describe
  was never built and is not built here: the case is what tells an operator to refund.

- **FR-017**: A deposit a provider has captured for a player on a break or self-excluded MUST NOT
  be credited, whatever the brand's setting, and MUST open a case of kind deposit refused, opened by
  the system, naming the player, the payment and the amount, for an operator to refund at the provider. One capture opens
  one case.

**Free rounds (amends specs 003, 011, 020)**

- **FR-005**: A win with no bet for its round, in a game session opened with a free-rounds reward,
  MUST be counted to that reward and MUST NOT be credited to real balance.
- **FR-006**: The game provider's status for a free-rounds grant MUST distinguish finished from
  processing, and a brand's read of the grant MUST return it. Rewards MUST read finished as a
  status of live free rounds, never as a reason to cancel them.
- **FR-007**: A free-rounds reward that is partly played MUST be finalised once its provider has
  reported it finished for five minutes, whatever its expiry. The reward is asked about at the
  provider no more often than every two minutes, and only while partly played. A reward nothing
  was played on is not asked about and expires unused, as in the original.
- **FR-008**: A finalised free-rounds reward whose winnings payment has not started MUST have it
  started without anyone acting, by a clock of the reward's own that survives a restart at any
  point of the finalisation. The payment is made once (constitution II).
- **FR-009**: The game provider simulator MUST be able to play what FR-005 to FR-007 need: a free
  round's win sent as a free credit, a trailing free credit of zero after a winning free round, a
  batch reported as one round, and a spent grant reported finished.

**Wagering (amends spec 003)**

- **FR-010**: The game's kind sent with a bet MUST be one of the kinds a brand sets a contribution
  rate for (slots, table, live dealer, poker, sports, bingo), mapped from the provider's category by
  the original's table; a category that is itself one of those kinds maps to itself; any other
  category counts in full.

**Callers (amends specs 001, 008, 006, 012, 005)**

- **FR-011**: Every route of the service class MUST name the services it admits. No route admits a
  caller for being in the project. A check that runs with the build MUST fail when a service-class
  route admits by project alone. Granted routes keep admitting their grantees; callers outside a
  cluster stay admitted as local. A route nothing calls admits no service. The house provider names
  the games it admits from its configuration. A status route an operator reads is admitted by the
  operator's sign-in alone.
- **FR-012**: The caller's address MUST be the one the platform's edge saw: the last forwarded
  entry, which the edge appends. Any other statement of the address is believed only from the
  brand's own player site server, which is an authenticated caller. The test address header is
  honoured only on an installation marked for tests, and such an installation cannot run a
  real-money brand. The mark is `TEST_INSTALLATION=true` in the installation's settings, renamed
  from `TRUST_TEST_ADDRESS` (amended by spec 029, 2026-12-06, FR-019). This holds for registration, sign-in, the session's recorded address, the
  geography lookup, a tracked click's address and a deposit's customer address, which is the
  player's own address carried from the player site through the deposit's start.
- **FR-013**: Gigadat's webhook MUST be refused, with an answer that makes Gigadat retry, when its
  sender's address is outside the configured source addresses. An empty configuration turns the
  check off; a malformed one stops the gateway starting. An installation that takes real money with
  Gigadat enabled and no source addresses is refused a real-money brand by the modules tool, the
  refusal naming the installation's settings as where it was read (amended by spec 029, 2026-12-06,
  FR-015). The
  vendor's agent does not run that check, as it does not yet report erasure; until it does, a
  real-money brand is applied with the tool.

**The game provider's reads of a player (amends specs 003, 008)**

- **FR-018**: `players` MUST serve the game provider, and no other caller, the profile fields a
  launch, a session check and the provider's profile read need (default currency, country, date of
  birth, time of registration), and MUST accept from it that a game was played, for the player's
  recently played list. Today both calls are refused, so the provider's profile read is answered an
  error, a session check answers a default country, and nothing is recorded as recently played.

**Realm (amends spec 001)**

- **FR-014**: The operators' realm MUST lock out repeated failed sign-ins with the original's
  settings, and MUST keep sign-in events for ninety days; a brand's player realm template MUST keep
  them for ninety days. A realm that already exists MUST be brought to these settings the next time
  its realm step runs, and a second run changes nothing.
**Evidence**

- **FR-015**: Each correction MUST be verified against this repository's code and the original at
  `3eac7e33a` before it is built; the verification, and any finding dropped or restated, is recorded
  in `research.md` with the `drift/` entry it answers.
- **FR-016**: Each correction MUST leave a test that fails on today's code.

### Changes from the original

- **Service routes name their callers (FR-011).** The original's equivalent (#928) is a network
  policy over its twin API. Here the platform already authenticates the caller; the change is that
  a route says which.
- **An interrupted finalisation is paid by the reward's own clock (FR-008).** The original's fix
  (#846) is to its award capability; the rule it restores (recorded before paid, paid once, resumed
  when interrupted) is the same, and the hole here is on a different path.
- **A deposit captured over a limit is the brand's choice, and always a case (FR-004).** The
  original credits and opens a case; specs 002 and 004 refused with no case. Both outcomes now
  exist, chosen per brand, and the refusal opens a case too.
- **A deposit captured for a player on a break or self-excluded opens a case (FR-017).** It is
  refused as before; the case is new, so the payment is not left unseen at the provider.
- **The caller's address is the last forwarded entry only (FR-012).** The original prefers the
  edge's own header; ankka's edge sets none, so a caller could. Here that header is believed only
  from the brand's own player site.
- **A deposit carries the player's address to the provider (FR-012).** Today the provider is sent
  the cluster's own address, as `players` starts the deposit; the original's site called the
  cashier itself.
- **A category that is itself a kind maps to itself (FR-010).** The original has only ST8's
  categories; eitheror's own games name theirs by kind.
- **A captured deposit that is refused opens a case of a new kind, deposit refused (FR-017).**
- **Not ready without Gigadat's source addresses (FR-013).** The original starts and leaves the
  check off. Here the installation's readiness says so, as it says of every other fact a real-money
  brand needs.
- **A free-rounds reward is asked about at the provider by its own clock (FR-007)**, not by a
  sweep over every grant.

### Out of scope

Each is a drift item with a spec of its own to come: the KYC rework; bonus claim sequencing and the
primary bonus; webhook-sized grants and `revoke_offer`; the bonus cap drawn at payout and the
turnover ledger; a rejected initiate, Cozeni's overpayment and the providers' new methods; payout
minimums and the password on a destination; the affiliate items; operator-set deposit presets; the
operator MCP server; the backoffice screens. The player's email-change routes, which the original
has deleted (#926), stay for the players drift spec: they are described player routes with
scenarios of their own (`features/players/profile.feature`), and removing them closes no hole.
Also out of scope: retaking the recordings these
corrections change (FR-001 to FR-003), which needs the original run locally and is a follow-up;
and the deposit-limit check for a caller that reaches the cashier with a merchant key and no
player sign-in.

### Key Entities

- **Responsible-gambling case**: gains the kinds deposit limit, opened by the system, and deposit refused.
- **Payment**: gains the time it was abandoned and the failure a capture superseded.
- **Free-rounds reward**: gains what its provider last reported and since when.
- **Service route**: gains the names of the services it admits.
- **Brand settings of responsible gambling**: hold the brand's choice for a deposit captured over a limit.
- **Caller's address**: the address the platform's edge saw for a request.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Of deposits a provider captures after the player closed the page, or after the
  payment failed or expired, 100% are credited exactly once.
- **SC-002**: A Gigadat webhook in the form Gigadat sends it moves its payment or payout every
  time; one from outside Gigadat's addresses moves none.
- **SC-003**: Across the simulator's free-round shapes, a player's real balance changes only by
  what the reward pays, and every reward's winnings are paid exactly once within ten minutes of the
  provider reporting it finished.
- **SC-004**: No finalised free-rounds reward is left with unpaid winnings after the service has
  been stopped at any point of the finalisation and started again.
- **SC-005**: A bet on a game of each kind moves wagering by the brand's rate for that kind, for
  every category the provider lists.
- **SC-006**: Zero service-class routes admit by project alone, and every call the services make
  to one another today is still admitted.
- **SC-007**: A caller cannot change the country a registration or sign-in is judged by with
  anything it sends.
- **SC-008**: Every correction has a test that fails before it and passes after.

## Assumptions

- The original at `3eac7e33a` (2026-12-04) is the reference; later changes to it are a later
  comparison's.
- The platform's edge appends the peer it accepted the connection from to the forwarded chain and
  sets no header of its own (ankka's documentation; research R12). Whether that peer is the sender
  on the GKE installation is checked there before real money.
- An installation says whether it is for tests through the same settings that say whether a brand
  may take real money.
- The original's table of provider categories (27 of ST8's, to five kinds) is carried as it stands;
  `bingo` has a rate here and no category of ST8's maps to it.
- The five minutes and two minutes of FR-007 are the original's.
- The services that call each service route today are exactly those the manifests' and specs'
  contracts name; the plan lists them per route from the code.
- Recording the original needs Trevor and a local run; this spec's build does not wait on it.

package io.eitheror.casino.gameprovider.rounds

import com.thinkmorestupidless.ankka.testkit.{EventSourcedTestKit, LogCapturing}
import com.thinkmorestupidless.ankka.core.Serializers.given
import io.eitheror.casino.contract.facts.RoundSettled.Outcome
import io.eitheror.casino.gameprovider.rounds.RoundCodecs.given
import io.eitheror.casino.gameprovider.rounds.RoundEvent.*

import java.time.Instant

/** The round's rules (FR-011, FR-013 to FR-015, FR-019, FR-020) through the entity alone. */
class RoundSuite extends munit.FunSuite with LogCapturing:

  private val at      = Instant.parse("2026-10-09T10:00:00Z")
  private val opening = RoundOpening("st8", "r-1", "p-1", "EUR", Some("book-of-ra"), Some("gs-1"), at)

  private def kit = EventSourcedTestKit.of(Round, "st8/r-1")

  private def ok(balance: Long) = StoredAnswer("ok", Some(balance), Some("EUR"))

  private def debit(id: String, amount: Long, balance: Long) =
    RecordTransaction(opening, ProviderTransaction(id, "debit", amount, None,
      Vector(Movement(Movement.Bet, id, Some(id), amount, s"w-$id")), ok(balance), at), opened = Some(OpenBet(id, id, amount, id)))

  private def credit(id: String, amount: Long, closed: Vector[String], movements: Vector[Movement], balance: Long) =
    RecordTransaction(opening, ProviderTransaction(id, "credit", amount, None, movements, ok(balance), at), closed = closed)

  test("a debit opens the round with an open bet and adds to the stake") {
    val k = kit
    val r = k.call(Round.record)(debit("t-1", 100, 900))
    assert(r.replyValue.first)
    assertEquals(r.events.map(_.getClass.getSimpleName), Vector("RoundOpened", "DebitRecorded"))
    assertEquals(k.currentState.openBets.map(_.walletKey), Vector("t-1"))
    assertEquals(k.currentState.totalStake, 100L)
    assertEquals(k.currentState.status, RoundState.Open)
  }

  test("a credit to a round with two debits settles both and publishes the win") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    k.call(Round.record)(debit("t-2", 200, 700))
    val r = k.call(Round.record)(credit("c-1", 500, Vector("t-1", "t-2"),
      Vector(Movement(Movement.Win, "c-1/t-1", Some("t-1"), 500, "w-c1"), Movement(Movement.Loss, "c-1/t-2", Some("t-2"), 0, "w-c2")), 1200))
    assertEquals(k.currentState.openBets, Vector.empty, "no bet of the round is left open")
    assertEquals(k.currentState.status, RoundState.Settled)
    val settled = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals(settled.outcome, Outcome.Win)
    assertEquals(settled.stake, 300L)
    assertEquals(settled.win, 500L)
    assertEquals(settled.providerTransactionIds, Vector("t-1", "t-2", "c-1"))
    assertEquals(settled.walletTransactionIds, Vector("w-t-1", "w-t-2", "w-c1", "w-c2"))
  }

  test("the game's name and type recorded at the opening travel on the settlement; an opening without them settles without") {
    val named = EventSourcedTestKit.of(Round, "st8/r-1")
    val withGame = opening.copy(gameName = Some("Book of Ra"), gameType = Some("slots"))
    named.call(Round.record)(debit("t-1", 100, 900).copy(opening = withGame))
    val r = named.call(Round.record)(credit("c-1", 0, Vector("t-1"), Vector(Movement(Movement.Loss, "c-1/t-1", Some("t-1"), 0, "w-c1")), 900)
      .copy(opening = opening))
    val settled = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals((settled.gameName, settled.gameType, settled.sessionId), (Some("Book of Ra"), Some("slots"), Some("gs-1")),
      "the first callback's opening, not a later one's")
    val plain = kit
    plain.call(Round.record)(debit("t-1", 100, 900))
    val p = plain.call(Round.record)(credit("c-1", 0, Vector("t-1"), Vector(Movement(Movement.Loss, "c-1/t-1", Some("t-1"), 0, "w-c1")), 900))
    assertEquals((p.eventOfType[RoundEvent.RoundSettled].summary.gameName, p.eventOfType[RoundEvent.RoundSettled].summary.gameType), (None, None))
  }

  test("a new round refuses an opening still to be looked up and records nothing; an open round records it as it is") {
    val k      = kit
    val lookup = opening.copy(gameLookup = true)
    val wanted = k.call(Round.record)(debit("t-1", 100, 900).copy(opening = lookup))
    assert(wanted.replyValue.openingWanted)
    assertEquals(wanted.events, Vector.empty)
    assert(k.currentState.isNew)
    val named = k.call(Round.record)(debit("t-1", 100, 900).copy(opening = opening.copy(gameName = Some("Book of Ra"), gameType = Some("slots"))))
    assert(!named.replyValue.openingWanted && named.replyValue.first)
    val later = k.call(Round.record)(debit("t-2", 100, 800).copy(opening = lookup))
    assert(!later.replyValue.openingWanted && later.replyValue.first, "an open round wants no opening")
    assertEquals(later.events.map(_.getClass.getSimpleName), Vector("DebitRecorded"))
    assertEquals(k.currentState.gameName, Some("Book of Ra"))
  }

  test("a zero credit settles every open bet as a loss and publishes outcome loss") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    val r = k.call(Round.record)(credit("c-1", 0, Vector("t-1"), Vector(Movement(Movement.Loss, "c-1/t-1", Some("t-1"), 0, "w-c1")), 900))
    assertEquals(r.eventOfType[RoundEvent.RoundSettled].summary.outcome, Outcome.Loss)
  }

  test("a credit with no open bet settles as a provider credit, outcome credit") {
    val k = kit
    val r = k.call(Round.record)(credit("c-1", 500, Vector.empty, Vector(Movement(Movement.ProviderCredit, "c-1", None, 500, "w-c1")), 1500))
    assertEquals(r.eventOfType[RoundEvent.RoundSettled].summary.outcome, Outcome.Credit)
  }

  test("a transaction recorded twice (its workflow step run again) replies the first answer and records nothing") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    val again = k.call(Round.record)(debit("t-1", 100, 123))
    assert(!again.replyValue.first)
    assertEquals(again.replyValue.answer, ok(900))
    assert(!again.persisted)
    assertEquals(k.currentState.transaction("t-1").map(_.answer), Some(ok(900)))
  }

  test("a conflicting repeat is recorded on the round") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    k.call(Round.recordConflict)(ConflictingRepeat("t-1", "amount 100 then 999", at))
    assertEquals(k.currentState.conflictingRepeats.map(_.transactionId), Vector("t-1"))
  }

  test("a free debit tags the round, and its credit settles with the win and the grant, moving nothing") {
    val k = kit
    k.call(Round.tagFreeRounds)(TagFreeRounds(opening, "grant-1"))
    k.call(Round.record)(RecordTransaction(opening, ProviderTransaction("t-1", "free_debit", 0, None, Vector.empty, ok(1000), at)))
    val r = k.call(Round.record)(credit("c-1", 250, Vector.empty, Vector.empty, 1000))
    val s = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals(s.freeRoundsGrant, Some("grant-1"))
    assertEquals((s.outcome, s.win, s.stake), (Outcome.Win, 250L, 0L))
    assertEquals(s.walletTransactionIds, Vector.empty)
  }

  test("a credit recorded on a round tagged with no debit settles win with no stake and no real parts (spec 034 FR-005)") {
    val k = kit
    k.call(Round.tagFreeRounds)(TagFreeRounds(opening, "grant-1"))
    val r = k.call(Round.record)(RecordTransaction(opening, ProviderTransaction("c-1", "free_credit", 500, None, Vector.empty, ok(1000), at)))
    val s = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals(s.freeRoundsGrant, Some("grant-1"))
    assertEquals((s.outcome, s.win, s.stake), (Outcome.Win, 500L, 0L))
    assertEquals((s.realStake, s.realWin), (Some(0L), Some(0L)))
    assertEquals(s.walletTransactionIds, Vector.empty)
  }

  test("a trailing zero free credit after a winning free round is recorded and publishes no second settlement (spec 034 review)") {
    val k = kit
    k.call(Round.tagFreeRounds)(TagFreeRounds(opening, "grant-1"))
    k.call(Round.record)(RecordTransaction(opening, ProviderTransaction("t-1", "free_debit", 0, None, Vector.empty, ok(1000), at)))
    val won = k.call(Round.record)(RecordTransaction(opening, ProviderTransaction("c-1", "free_credit", 250, None, Vector.empty, ok(1000), at)))
    assertEquals(won.eventOfType[RoundEvent.RoundSettled].summary.outcome, Outcome.Win)
    val trailing = k.call(Round.record)(RecordTransaction(opening, ProviderTransaction("c-2", "free_credit", 0, None, Vector.empty, ok(1000), at)))
    assert(trailing.replyValue.first)
    assertEquals(trailing.events.map(_.getClass.getSimpleName), Vector("CreditRecorded"),
      "a second round_settled would turn the win into a loss and list the round again")
    assertEquals((k.currentState.status, k.currentState.win), (RoundState.Settled, 250L))
    assert(k.currentState.transaction("c-2").isDefined, "the trailing credit is still remembered, so its retry is a repeat")
  }

  test("a second non-zero credit on a settled round still publishes the round's new totals") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    k.call(Round.record)(credit("c-1", 300, Vector("t-1"), Vector(Movement(Movement.Win, "c-1/t-1", Some("t-1"), 300, "w-c1")), 1200))
    val r = k.call(Round.record)(credit("c-2", 200, Vector.empty, Vector(Movement(Movement.Win, "c-2", None, 200, "w-c2")), 1400))
    assertEquals(r.eventOfType[RoundEvent.RoundSettled].summary.win, 500L)
  }

  test("an unacknowledged callback records no transaction, and is cleared when its retry is recorded") {
    val k     = kit
    val entry = UnacknowledgedEntry("c-1", "credit", "credit", 500, "wallet unreachable", "{}", at)
    k.call(Round.record)(debit("t-1", 100, 900))
    assert(k.call(Round.recordUnacknowledged)(RecordUnacknowledged(opening, entry)).replyValue)
    assertEquals((k.currentState.transaction("c-1"), k.currentState.openUnacknowledged("c-1").isDefined), (None, true))
    k.call(Round.record)(credit("c-1", 500, Vector("t-1"), Vector(Movement(Movement.Win, "c-1/t-1", Some("t-1"), 500, "w")), 1400)
      .copy(clearedBy = Some(Cleared(Cleared.ProviderRetry, None, None, at))))
    assertEquals(k.currentState.unacknowledged.head.cleared.map(_.how), Some(Cleared.ProviderRetry))
    assert(k.currentState.openUnacknowledged("c-1").isEmpty)
  }

  test("an operator's resolve clears an entry with its reason and operator and moves nothing") {
    val k = kit
    k.call(Round.recordUnacknowledged)(RecordUnacknowledged(opening, UnacknowledgedEntry("c-1", "credit", "credit", 500, "down", "{}", at)))
    assert(k.call(Round.clear)(ClearUnacknowledged("c-1", Cleared(Cleared.OperatorResolve, Some("paid by hand"), Some("op-1"), at))).replyValue)
    val cleared = k.currentState.unacknowledged.head.cleared.get
    assertEquals((cleared.reason, cleared.operator), (Some("paid by hand"), Some("op-1")))
    assert(!k.call(Round.clear)(ClearUnacknowledged("c-1", cleared)).replyValue, "nothing open to clear twice")
    assertEquals(k.currentState.transactions, Vector.empty)
  }

  test("an answered key is never reopened as unacknowledged") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    assert(!k.call(Round.recordUnacknowledged)(RecordUnacknowledged(opening, UnacknowledgedEntry("t-1", "debit", "debit", 100, "x", "{}", at))).replyValue)
  }

  test("a refused debit is answered and remembered, and opens no bet") {
    val k = kit
    k.call(Round.record)(RecordTransaction(opening, ProviderTransaction("t-1", "debit", 100, None, Vector.empty, StoredAnswer("not_enough_money", Some(50), Some("EUR")), at)))
    assertEquals(k.currentState.openBets, Vector.empty)
    assertEquals(k.currentState.totalStake, 0L)
    assertEquals(k.currentState.transaction("t-1").map(_.answer.status), Some("not_enough_money"))
  }

  // ── Cancels (US3) ────────────────────────────────────────────────────────────────────────────

  private def cancel(id: String, refs: String, closed: Vector[String], stake: Long, win: Long, movements: Vector[Movement]) =
    RecordTransaction(opening, ProviderTransaction(id, "cancel", 0, Some(refs), movements, ok(1000), at),
      closed = closed, stakeReturned = stake, winReturned = win)

  test("cancelling the last open bet closes the round as cancelled and publishes it") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    val r = k.call(Round.record)(cancel("x-1", "t-1", Vector("t-1"), 100, 0, Vector(Movement(Movement.Rollback, "x-1", Some("t-1"), 100, "w-x1"))))
    assertEquals(k.currentState.status, RoundState.Cancelled)
    val s = r.eventOfType[RoundEvent.RoundCancelled].summary
    assertEquals((s.outcome, s.stake, s.win), (Outcome.Cancelled, 0L, 0L))
  }

  test("cancelling one of two debits leaves the round open") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    k.call(Round.record)(debit("t-2", 100, 800))
    val r = k.call(Round.record)(cancel("x-1", "t-1", Vector("t-1"), 100, 0, Vector.empty))
    assertEquals(k.currentState.status, RoundState.Open)
    assert(!r.events.exists(_.isInstanceOf[RoundEvent.RoundCancelled]))
  }

  test("cancelling a credit on a cancelled round lowers the win and leaves the round cancelled") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    k.call(Round.record)(credit("c-1", 500, Vector("t-1"), Vector(Movement(Movement.Win, "c-1/t-1", Some("t-1"), 500, "w")), 1400))
    k.call(Round.record)(cancel("x-1", "t-1", Vector.empty, 100, 0, Vector(Movement(Movement.ProviderCredit, "x-1", None, 100, "w2"))))
    assertEquals(k.currentState.status, RoundState.Cancelled)
    val r = k.call(Round.record)(cancel("x-2", "c-1", Vector.empty, 0, 500, Vector(Movement(Movement.Bet, "x-2", Some("x-2"), 500, "w3"))))
    assertEquals(k.currentState.status, RoundState.Cancelled)
    assertEquals(k.currentState.win, 0L)
    assert(!r.events.exists(e => e.isInstanceOf[RoundEvent.RoundCancelled] || e.isInstanceOf[RoundEvent.RoundSettled]))
  }

  test("a transaction already cancelled is known as such") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    k.call(Round.record)(cancel("x-1", "t-1", Vector("t-1"), 100, 0, Vector.empty))
    assert(k.currentState.cancelled("t-1"))
    assert(!k.currentState.cancelled("t-2"))
  }

  // ── spec 016 G3, G7 ─────────────────────────────────────────────────────────────────────────────

  private def realDebit(id: String, amount: Long, real: Option[Long]) =
    RecordTransaction(opening, ProviderTransaction(id, "debit", amount, None,
      Vector(Movement(Movement.Bet, id, Some(id), amount, s"w-$id", real)), ok(1000), at), opened = Some(OpenBet(id, id, amount, id)))

  test("the settlement carries the round's opening time (spec 016 G3)") {
    val k      = kit
    val opened = at.minusSeconds(30)
    k.call(Round.record)(debit("t-1", 100, 900).copy(opening = opening.copy(at = opened)))
    val r = k.call(Round.record)(credit("c-1", 0, Vector("t-1"), Vector(Movement(Movement.Loss, "c-1/t-1", Some("t-1"), 0, "w-c1", Some(0))), 900))
    assertEquals(r.eventOfType[RoundEvent.RoundSettled].summary.openedAt, Some(opened))
  }

  test("the real stake and win are the wallet's real parts of the bets and wins, a bonus-funded part left out (spec 016 G7)") {
    val k = kit
    k.call(Round.record)(realDebit("t-1", 100, Some(100)))
    k.call(Round.record)(realDebit("t-2", 200, Some(50)))
    val r = k.call(Round.record)(credit("c-1", 500, Vector("t-1", "t-2"), Vector(
      Movement(Movement.Win, "c-1/t-1", Some("t-1"), 500, "w-c1", Some(400)),
      Movement(Movement.Loss, "c-1/t-2", Some("t-2"), 0, "w-c2", Some(0))), 1200))
    val s = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals((s.stake, s.win), (300L, 500L))
    assertEquals((s.realStake, s.realWin), (Some(150L), Some(400L)))
  }

  test("a standalone provider credit counts as a real win when it landed on real balance (spec 016 G7)") {
    val k = kit
    val r = k.call(Round.record)(credit("c-1", 300, Vector.empty, Vector(Movement(Movement.ProviderCredit, "c-1", None, 300, "w-c1", Some(300))), 1300))
    val s = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals((s.realStake, s.realWin), (Some(0L), Some(300L)))
  }

  test("a rolled-back bet's real part comes off the real stake, and a cancelled credit's off the real win (spec 016 G7)") {
    val k = kit
    k.call(Round.record)(realDebit("t-1", 100, Some(100)))
    k.call(Round.record)(realDebit("t-2", 200, Some(200)))
    k.call(Round.record)(cancel("x-1", "t-1", Vector("t-1"), 100, 0, Vector(Movement(Movement.Rollback, "x-1", Some("t-1"), 100, "w-x1", Some(100)))))
    k.call(Round.record)(credit("c-1", 500, Vector("t-2"), Vector(Movement(Movement.Win, "c-1/t-2", Some("t-2"), 500, "w-c1", Some(500))), 1300))
    assertEquals(k.currentState.realStakeAndWin, (Some(200L), Some(500L)))
    k.call(Round.record)(cancel("x-2", "c-1", Vector.empty, 0, 500, Vector(Movement(Movement.Bet, "x-2", Some("x-2"), 500, "w-x2", Some(500)))))
    assertEquals(k.currentState.realStakeAndWin, (Some(200L), Some(0L)))
  }

  test("a movement recorded without its real part leaves the real figure out rather than guess it (spec 016 G7)") {
    val k = kit
    k.call(Round.record)(debit("t-1", 100, 900))
    val r = k.call(Round.record)(credit("c-1", 200, Vector("t-1"), Vector(Movement(Movement.Win, "c-1/t-1", Some("t-1"), 200, "w-c1", Some(200))), 1100))
    val s = r.eventOfType[RoundEvent.RoundSettled].summary
    assertEquals((s.realStake, s.realWin), (None, Some(200L)))
  }

  test("a free round's opening, recorded by its tag, names the grant for round_opened (spec 016 G3)") {
    val k = kit
    val r = k.call(Round.tagFreeRounds)(TagFreeRounds(opening, "grant-1"))
    assertEquals(r.events.collect { case RoundOpened(o) => o.freeRoundsGrant }, Vector(Some("grant-1")))
  }

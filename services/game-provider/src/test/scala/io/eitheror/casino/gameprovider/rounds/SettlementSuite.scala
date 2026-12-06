package io.eitheror.casino.gameprovider.rounds

import com.thinkmorestupidless.ankka.testkit.LogCapturing
import io.eitheror.casino.gameprovider.rounds.WalletCall.*

import java.time.Instant

/** FR-014's decision, taken from the requirement rather than from the code. */
class SettlementSuite extends munit.FunSuite with LogCapturing:

  private val b1 = OpenBet("t-1", "t-1", 100, "t-1")
  private val b2 = OpenBet("t-2", "t-2", 200, "t-2")
  private val b3 = OpenBet("t-3", "t-3", 300, "t-3")

  test("a credit to a round with two debits settles the first with the win and the second as a loss") {
    assertEquals(Settlement.credit(Vector(b1, b2), "c-1", 500, freeRounds = false),
      Vector(Win("c-1/t-1", "t-1", 500, "t-1"), Loss("c-1/t-2", "t-2", "t-2")))
  }

  test("every open bet is settled, however many debits the round had") {
    val calls = Settlement.credit(Vector(b1, b2, b3), "c-1", 500, freeRounds = false)
    assertEquals(calls.size, 3)
    assertEquals(calls.collect { case w: Win => w.bet; case l: Loss => l.bet }, Vector("t-1", "t-2", "t-3"))
  }

  test("a zero credit settles every open bet as a loss") {
    assertEquals(Settlement.credit(Vector(b1, b2), "c-1", 0, freeRounds = false),
      Vector(Loss("c-1/t-1", "t-1", "t-1"), Loss("c-1/t-2", "t-2", "t-2")))
  }

  test("a credit to a round with no open bet is a provider credit keyed by the credit's id") {
    assertEquals(Settlement.credit(Vector.empty, "c-1", 500, freeRounds = false), Vector(ProviderCredit("c-1", 500)))
  }

  test("a zero credit to a round with no open bet moves nothing") {
    assertEquals(Settlement.credit(Vector.empty, "c-1", 0, freeRounds = false), Vector.empty)
  }

  test("a round marked with free rounds is credited nothing by this service") {
    assertEquals(Settlement.credit(Vector(b1), "c-1", 500, freeRounds = true), Vector.empty)
    assertEquals(Settlement.credit(Vector.empty, "c-1", 500, freeRounds = true), Vector.empty)
  }

  test("each movement's key names the credit and the bet, so each is idempotent on its own") {
    val keys = Settlement.credit(Vector(b1, b2), "c-9", 1, freeRounds = false).map {
      case Win(k, _, _, _) => k; case Loss(k, _, _) => k; case ProviderCredit(k, _) => k
    }
    assertEquals(keys, Vector("c-9/t-1", "c-9/t-2"))
    assertEquals(keys.distinct.size, keys.size)
  }

  // ── a credit with no debit in a free-rounds game session (spec 034 FR-005, research R7) ─────────

  private val at = Instant.parse("2026-10-09T10:00:00Z")
  private def tx(id: String, kind: String, amount: Long, status: String = "ok") =
    ProviderTransaction(id, kind, amount, None, Vector.empty, StoredAnswer(status), at)

  test("a credit with no debit in its round takes the session's grant") {
    assertEquals(Settlement.creditOnly(RoundState(), 500, Some("grant-1")), Some("grant-1"))
  }

  test("a second win on a real-money round whose bet is settled stays a provider credit, not the session's grant") {
    val settled = RoundState(status = RoundState.Settled, transactions = Vector(tx("t-1", "debit", 100), tx("c-1", "credit", 200)))
    assertEquals(Settlement.creditOnly(settled, 500, Some("grant-1")), None)
  }

  test("a debit that was refused is no debit: the credit takes the session's grant") {
    assertEquals(Settlement.creditOnly(RoundState(transactions = Vector(tx("t-1", "debit", 100, "not_enough_money"))), 500, Some("grant-1")),
      Some("grant-1"))
  }

  test("a zero credit with no debit takes no grant") {
    assertEquals(Settlement.creditOnly(RoundState(), 0, Some("grant-1")), None)
  }

  test("a credit with no debit in a session with no grant takes none") {
    assertEquals(Settlement.creditOnly(RoundState(), 500, None), None)
  }

  test("a round already tagged is not tagged again") {
    assertEquals(Settlement.creditOnly(RoundState(freeRoundsGrant = Some("grant-1")), 500, Some("grant-1")), None)
  }

package io.eitheror.casino.gameprovider.it

import io.eitheror.casino.contract.facts.RoundSettled
import io.eitheror.casino.gameprovider.Json
import io.eitheror.casino.gameprovider.Json.*

/**
 * The free-round shapes a provider sends (spec 034 FR-005, FR-009, SC-003), each through the signed callbacks
 * under a session ticket carrying a grant: the wallet is asked for no provider credit and no win, and the
 * round's `round_settled` carries the grant with the win, for the rewards to settle.
 */
class FreeRoundShapesSuite extends SharedKitSuite:

  private def player = s"$run-player"
  private def grant  = s"$run-grant"

  private def ticket(): String =
    kit.wallet.set(player, "EUR", 10_000)
    kit.sessionTicket(player, grant = Some(grant))

  private def send(callback: String, token: String, tx: String, round: String, amount: String, kind: String): Reply =
    val r = kit.callback(callback, Json.obj("token" -> token, "transaction_id" -> s"$run-$tx", "round" -> s"$run-$round",
      "amount" -> amount, "currency" -> "EUR", "provider_kind" -> kind))
    assertEquals((r.status, r.word), (200, "ok"), r.text)
    r

  private def settledFacts(round: String): Vector[RoundSettled] = kit.roundsPublished.filter(_.providerRoundId == s"$run-$round")

  private def settled(round: String): RoundSettled = kit.eventually(s"round_settled for $run-$round")(settledFacts(round).headOption)

  /** No real money moved: no win, no provider credit, and the balance as it was. */
  private def nothingCredited(): Unit =
    assertEquals(kit.wallet.calls("provider-credits") ++ kit.wallet.calls("wins") ++ kit.wallet.calls("bets"), Vector.empty)
    assertEquals(kit.wallet.balance(player, "EUR"), (10_000L, 0L))

  private def carriesTheGrant(f: RoundSettled, win: Long): Unit =
    assertEquals((f.freeRoundsGrant, f.winCents.value, f.stakeCents.value, f.outcome), (Some(grant), win, 0L, "win"))
    assertEquals(f.walletTransactionIds, Vector.empty)

  test("a free credit: a free debit of zero, then a free credit of the win") {
    val t = ticket()
    send("debit", t, "d", "r", "0.00", "free_debit")
    send("credit", t, "c", "r", "2.50", "free_credit")
    carriesTheGrant(settled("r"), 250)
    nothingCredited()
  }

  test("a trailing free credit of zero after a winning free round moves nothing and leaves the win on the fact") {
    val t = ticket()
    send("debit", t, "d", "r", "0.00", "free_debit")
    send("credit", t, "c", "r", "2.50", "free_credit")
    send("credit", t, "trailing", "r", "0.00", "free_credit")
    carriesTheGrant(settled("r"), 250)
    kit.eventually("the trailing credit recorded")(Option.when(kit.round(s"$run-r").transaction(s"$run-trailing").isDefined)(()))
    assert(settledFacts("r").forall(_.freeRoundsGrant.contains(grant)), settledFacts("r").toString)
    nothingCredited()
  }

  test("a batch reported as one round: a free debit, a free credit of the whole batch's win, and a trailing zero") {
    val t = ticket()
    send("debit", t, "d", "batch", "0.00", "free_debit")
    send("credit", t, "c", "batch", "12.40", "free_credit")
    send("credit", t, "trailing", "batch", "0.00", "free_credit")
    carriesTheGrant(settled("batch"), 1240)
    nothingCredited()
  }

  test("a credit with no debit in its round takes the session's grant and is not credited (FR-005)") {
    val t = ticket()
    send("credit", t, "c", "lone", "3.00", "free_credit")
    carriesTheGrant(settled("lone"), 300)
    assertEquals(kit.round(s"$run-lone").freeRoundsGrant, Some(grant))
    nothingCredited()
  }

  test("the provider's retry of a credit with no debit is answered the same and moves nothing") {
    val t = ticket()
    send("credit", t, "c", "lone", "3.00", "credit")
    send("credit", t, "c", "lone", "3.00", "credit")
    carriesTheGrant(settled("lone"), 300)
    nothingCredited()
  }

  test("a credit with no debit in a session with no grant is still a provider credit") {
    kit.wallet.set(player, "EUR", 10_000)
    val t = kit.sessionTicket(player)
    send("credit", t, "c", "lone", "3.00", "credit")
    assertEquals(kit.wallet.calls("provider-credits").flatMap(_.json).flatMap(_.text("key")), Vector(s"$run-c"))
  }

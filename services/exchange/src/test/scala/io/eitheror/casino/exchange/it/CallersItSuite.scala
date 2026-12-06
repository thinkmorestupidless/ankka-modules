package io.eitheror.casino.exchange.it

import com.thinkmorestupidless.ankka.testkit.LogCapturing

import java.util.UUID
import scala.concurrent.duration.*

/** Spec 034 FR-011 (research/callers.md row 3): each of the exchange's service routes serves the service it names, and no other. */
class CallersItSuite extends munit.FunSuite with LogCapturing:
  override val munitTimeout: Duration = 300.seconds

  private def kit = SharedKit.kit
  override def beforeEach(context: BeforeEach): Unit = kit.reset()

  private def open(market: String, as: String) =
    kit.json("POST", kit.servicePath(s"/markets/$market/open"), io.eitheror.casino.exchange.Json.obj("outcomes" -> Vector("yes", "no"),
      "currency" -> "EUR", "unit" -> 100L, "maxOrderCost" -> 100000L, "maxPosition" -> 10000L, "takerFeeBps" -> 0, "at" -> kit.now().toString),
      kit.asService(as))

  private def erase(player: String, as: String) = kit.request("POST", kit.servicePath(s"/erasure/players/$player"), headers = kit.asService(as))

  test("a book's commands serve markets and refuse another service of the brand") {
    val m = s"callers-${UUID.randomUUID().toString.take(8)}"
    Vector("players", "wallet", "backoffice").foreach(name => assertEquals(open(m, name).status, 403, name))
    assertEquals(open(m, "markets").status, 200)
  }

  test("the erasure serves players and refuses another service of the brand") {
    val p = s"callers-${UUID.randomUUID().toString.take(6)}"
    Vector("markets", "wallet", "backoffice").foreach(name => assertEquals(erase(p, name).status, 403, name))
    assertEquals(erase(p, "players").status, 200)
  }

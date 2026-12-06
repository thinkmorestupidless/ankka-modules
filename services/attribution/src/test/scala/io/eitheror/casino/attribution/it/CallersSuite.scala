package io.eitheror.casino.attribution.it

import com.thinkmorestupidless.ankka.testkit.LogCapturing

import scala.concurrent.duration.*

/** Spec 034 FR-011 (research/callers.md row 1): the attribution's service route names `players`, and no other service of the brand. */
class CallersSuite extends munit.FunSuite with LogCapturing:
  override val munitTimeout: Duration = 300.seconds

  private def kit = SharedKit.kit
  override def beforeEach(context: BeforeEach): Unit = kit.reset()

  private def erase(player: String, as: String) =
    kit.request("POST", s"/v1/casino/brands/${kit.brand}/attribution/players/$player/erasure", headers = kit.asService(as))

  test("the erasure serves players and refuses any other service of the brand") {
    val player = kit.fresh("p")
    Vector("rewards", "engagement", "backoffice", "player-site").foreach { name =>
      val r = erase(player, name)
      assertEquals(r.status, 403, s"$name: ${r.text}")
    }
    val r = erase(player, "players")
    assertEquals(r.status, 200, r.text)
  }

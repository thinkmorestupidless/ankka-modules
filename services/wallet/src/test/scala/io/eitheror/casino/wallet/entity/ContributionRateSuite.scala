package io.eitheror.casino.wallet.entity

import com.thinkmorestupidless.ankka.testkit.{EventSourcedTestKit, LogCapturing}
import io.eitheror.casino.wallet.config.BrandConfig

import java.time.Instant

/**
 * A bet's wagering contribution by the kind of game it carries (spec 034 FR-010, SC-005): the brand's rate for
 * the kind game-provider sends as `gameType`, and a bet of no kind at the default rate, in full. The switches are
 * the brand configuration's, as the bet route takes them (`ServiceEndpoint`: `brandConfig.switchesFor(r.gameType)`).
 */
class ContributionRateSuite extends munit.FunSuite with LogCapturing:

  private val t0    = Instant.parse("2026-10-09T10:00:00Z")
  private val brand = BrandConfig(contributionRateByGameType = Map("slots" -> 100L, "table" -> 10L))

  /** A wallet of 10000 real balance with one active record of 2000 under a wagering requirement of 100000. */
  private def wallet(id: String) =
    val kit = EventSourcedTestKit.of(WalletEntity, s"$id/EUR")
    kit.call(WalletEntity.deposit)(Deposit("pay-1", 10000, "dreamzpay", "t1", "dreamzpay", "card", TurnoverTerms(0, "gross_wagered"), t0))
    kit.call(WalletEntity.award)(Award("grant-1", "bonus-1", 2000, 50, 4000, 0, None, Rules(), None, t0))
    kit

  private def progress(kit: EventSourcedTestKit[WalletEntity, WalletState, WalletEvent]): Long =
    kit.currentState.openRecords.map(_.releasedProgress).sum

  private def bet(kit: EventSourcedTestKit[WalletEntity, WalletState, WalletEvent], key: String, kind: String, amount: Long): Unit =
    val placed = kit.call(WalletEntity.placeBet)(PlaceBet(key, s"r-$key", "game-1", "s1", "st8", kind, amount, allowNegative = false,
      brand.switchesFor(kind), t0))
    assert(!placed.isError, placed.toString)

  test("a bet on a table game at the brand's rate of 10 contributes a tenth of its amount") {
    val kit    = wallet("table")
    val before = progress(kit)
    bet(kit, "b-1", "table", 1000)
    assertEquals(progress(kit) - before, 100L)
  }

  test("a bet of no kind contributes in full, at the default rate") {
    val kit    = wallet("none")
    val before = progress(kit)
    assertEquals(brand.switchesFor("").contributionRate, BrandConfig.DefaultRate)
    bet(kit, "b-1", "", 1000)
    assertEquals(progress(kit) - before, 1000L)
  }

  test("a bet carrying the provider's own category rather than a kind is not at the kind's rate: it counts in full") {
    val kit    = wallet("raw")
    val before = progress(kit)
    bet(kit, "b-1", "Table Games", 1000)
    assertEquals(progress(kit) - before, 1000L)
  }

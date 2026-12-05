package io.eitheror.casino.gameprovider.catalogue

import com.thinkmorestupidless.ankka.testkit.LogCapturing

/**
 * The kind of game a bet carries (spec 034 FR-010, research R15): the original's table
 * (`GameContributionCategory.scala`, `GameContributionCategorySpec`), then a category that is itself a kind.
 */
class ContributionKindSuite extends munit.FunSuite with LogCapturing:

  /** ST8's categories in the production catalogue (2026-11-04), with the kind each maps to. */
  private val table: Seq[(String, Option[String])] = Seq(
    "Video Slots"       -> Some("slots"),
    "Table Games"       -> Some("table"),
    "Blackjack"         -> Some("table"),
    "Roulette"          -> Some("table"),
    "Baccarat"          -> Some("table"),
    "Dragon Tiger"      -> Some("table"),
    "Craps"             -> Some("table"),
    "Top Card"          -> Some("table"),
    "Live Dealer"       -> Some("live_dealer"),
    "Live Blackjack"    -> Some("live_dealer"),
    "Live Baccarat"     -> Some("live_dealer"),
    "Live Roulette"     -> Some("live_dealer"),
    "Live Poker"        -> Some("live_dealer"),
    "Live Sic Bo"       -> Some("live_dealer"),
    "Live Dragon Tiger" -> Some("live_dealer"),
    "Live Lottery"      -> Some("live_dealer"),
    "Live Lobby"        -> Some("live_dealer"),
    "Game Show"         -> Some("live_dealer"),
    "Money Wheel"       -> Some("live_dealer"),
    "Poker"             -> Some("poker"),
    "Virtual Sports"    -> Some("sports"),
    "Casual Games"      -> None,
    "Crash Games"       -> None,
    "Scratch Card"      -> None,
    "Lottery"           -> None,
    "Fishing Games"     -> None,
    "Lobby"             -> None
  )

  private val kinds = Set("slots", "table", "live_dealer", "poker", "sports", "bingo")

  test("each of ST8's 27 categories maps as the original's table does: 21 to five kinds, six to none") {
    table.foreach((category, kind) => assertEquals(ContributionKind.of(category), kind, category))
    assertEquals(table.count(_._2.isDefined), 21)
    assertEquals(table.flatMap(_._2).toSet, Set("slots", "table", "live_dealer", "poker", "sports"))
  }

  test("every category maps to one kind a brand sets a rate for, or to none") {
    table.foreach((category, _) => assert(ContributionKind.of(category).forall(kinds), category))
    assertEquals(ContributionKind.Kinds, kinds)
  }

  test("a category is matched trimmed and in any case") {
    assertEquals(ContributionKind.of("  video slots "), Some("slots"))
    assertEquals(ContributionKind.of("LIVE BLACKJACK"), Some("live_dealer"))
  }

  test("a category that is itself one of the six kinds maps to itself") {
    kinds.foreach(k => assertEquals(ContributionKind.of(k), Some(k), k))
    assertEquals(ContributionKind.of(" Table "), Some("table"))
  }

  test("a blank or unknown category maps to none") {
    Seq("", "   ", "pools", "Fishing", "Slots Deluxe", "live_dealers").foreach(c => assertEquals(ContributionKind.of(c), None, c))
  }

package io.eitheror.casino.gameprovider.catalogue

/**
 * The kind of game a bet carries to the wallet, which weights the bet's wagering by the brand's rate for that
 * kind (spec 034 FR-010, research R15). The provider's category is free text; the original's table
 * (`GameContributionCategory.scala`, commit `c7424a6dd`) maps ST8's 27 categories, 21 to five kinds and six to
 * none on purpose. A category that is itself one of the six kinds maps to itself, so eitheror's own games, which
 * name theirs by kind, count at the brand's rate. Anything else, or a blank, is none: the wallet counts it in full,
 * so a new category never blocks wagering. Matched trimmed and in any case. `bingo` has a rate and no category.
 */
object ContributionKind:

  val Slots      = "slots"
  val Table      = "table"
  val LiveDealer = "live_dealer"
  val Poker      = "poker"
  val Sports     = "sports"
  val Bingo      = "bingo"

  /** The kinds a brand sets a contribution rate for. */
  val Kinds: Set[String] = Set(Slots, Table, LiveDealer, Poker, Sports, Bingo)

  /** ST8's category, lower-cased, to its kind. Left out on purpose: Casual Games, Crash Games, Scratch Card, Lottery, Fishing Games, Lobby. */
  private val byCategory: Map[String, String] = Map(
    "video slots"       -> Slots,
    "table games"       -> Table,
    "blackjack"         -> Table,
    "roulette"          -> Table,
    "baccarat"          -> Table,
    "dragon tiger"      -> Table,
    "craps"             -> Table,
    "top card"          -> Table,
    "live dealer"       -> LiveDealer,
    "live blackjack"    -> LiveDealer,
    "live baccarat"     -> LiveDealer,
    "live roulette"     -> LiveDealer,
    "live poker"        -> LiveDealer,
    "live sic bo"       -> LiveDealer,
    "live dragon tiger" -> LiveDealer,
    "live lottery"      -> LiveDealer,
    "live lobby"        -> LiveDealer,
    "game show"         -> LiveDealer,
    "money wheel"       -> LiveDealer,
    "poker"             -> Poker,
    "virtual sports"    -> Sports
  )

  def of(category: String): Option[String] =
    val key = category.trim.toLowerCase(java.util.Locale.ROOT)
    byCategory.get(key).orElse(Option.when(Kinds(key))(key))

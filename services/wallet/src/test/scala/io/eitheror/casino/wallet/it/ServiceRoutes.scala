package io.eitheror.casino.wallet.it

import com.thinkmorestupidless.ankka.http.Caller

/**
 * Every route of the wallet's `ServiceEndpoint` and the services it names (spec 034 FR-011;
 * research/callers.md rows 15 to 21), as the kit calls them: in-project services as
 * `Caller.Service(Harness.Project, name)`, the two granted routes as `payments/merchant`, the
 * clearing routes also as the pool's `clearing` the kit grants them to. A route with no callers is
 * one no service calls (`Acl.DenyAll`, spec 034 D6) or the status route, which is the operator's alone (D7).
 */
object ServiceRoutes:

  final case class Route(group: String, method: String, path: String, callers: Vector[Caller]):
    def body: Option[String] = Option.when(method == "POST" || method == "PUT")("{}")
    override def toString: String = s"$method $path"

  private def in(names: String*): Vector[Caller] = names.toVector.map(Caller.Service(Harness.Project, _))

  private val merchant = Caller.Service("payments", "merchant")
  private val clearing = Caller.Service(Harness.PoolProject, "clearing")

  /** The routes for `brand`, on player `player`'s EUR wallet and a pool and a clearing account no other test uses. */
  def of(brand: String, player: String = "acl-p"): Vector[Route] =
    val b = s"/v1/casino/brands/$brand"
    val w = s"$b/wallets/$player/EUR"
    val a = s"$b/accounts"
    def group(name: String, callers: Vector[Caller])(routes: (String, String)*): Vector[Route] =
      routes.toVector.map((method, path) => Route(name, method, path, callers))
    Vector(
      group("status", Vector.empty)("GET" -> s"$b/wallet/status"),
      group("bets", in("game-provider"))("POST" -> s"$w/bets", "POST" -> s"$w/wins", "POST" -> s"$w/rollbacks", "POST" -> s"$w/losses"),
      group("provider credits", in("game-provider", "rewards"))("POST" -> s"$w/provider-credits"),
      group("restricted funds", in("rewards"))(
        "POST" -> s"$w/awards", "POST" -> s"$w/awards/forfeit", "POST" -> s"$w/awards/cancel", "POST" -> s"$w/awards/close-pending-cap",
        "POST" -> s"$w/awards/switch", "GET" -> s"$w/restricted-funds"),
      group("holds", in("payouts"))("POST" -> s"$w/holds", "POST" -> s"$w/holds/release", "POST" -> s"$w/holds/confirm", "POST" -> s"$w/holds/reverse"),
      group("hold preview", in("payouts", "support-agent"))("GET" -> s"$w/holds/preview?amount=1"),
      group("balance", in("game-provider", "support-agent"))("GET" -> s"$w/balance"),
      group("transactions", in("support-agent"))("GET" -> s"$w/transactions"),
      group("deposit sums", in("players"))("GET" -> s"$w/deposit-sums"),
      group("reservations and settlements", in("exchange"))(
        "POST" -> s"$w/reservations", "POST" -> s"$w/reservations/release", "POST" -> s"$b/settlements"),
      group("pool accounts", in("exchange"))(
        "POST" -> s"$a/pool/m-acl/splits", "POST" -> s"$a/pool/m-acl/merges", "POST" -> s"$a/pool/m-acl/payments",
        "GET" -> s"$a/pool/m-acl/balance?currency=EUR"),
      group("clearing accounts", in("exchange") :+ clearing)("POST" -> s"$a/clearing/c-acl/moves", "PUT" -> s"$a/clearing/c-acl/credit-line"),
      group("erasure", in("players"))("POST" -> s"$b/erasure/players/$player"),
      group("granted to payments", Vector(merchant))("POST" -> s"$w/deposits", "POST" -> s"$b/payments/pay-acl/outcome"),
      group("no caller (spec 002)", Vector.empty)(
        "PUT" -> s"$b/wallet-config/bet-switches", "POST" -> s"$w/adjustments", "GET" -> s"$w/lifetime-totals", "GET" -> s"$w/sums?type=deposit")
    ).flatten

  /** ankka's refusal of a caller the route's ACL does not admit: a 403 with this reason, never a wallet refusal. */
  def refusedByAcl(answer: (Int, String)): Boolean =
    answer._1 == 403 && answer._2.contains("not permitted by this endpoint's acl")

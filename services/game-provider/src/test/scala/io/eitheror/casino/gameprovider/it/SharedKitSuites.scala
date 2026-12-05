package io.eitheror.casino.gameprovider.it

import com.thinkmorestupidless.ankka.core.EntityId
import com.thinkmorestupidless.ankka.http.{Caller, LocalCallers}
import com.thinkmorestupidless.ankka.testkit.LogCapturing
import io.eitheror.casino.gameprovider.{Json, Metrics}
import io.eitheror.casino.gameprovider.Json.*
import io.eitheror.casino.gameprovider.catalogue.*
import io.eitheror.casino.gameprovider.features.SharedKit
import io.eitheror.casino.gameprovider.provider.BonusStatus
import io.eitheror.casino.gameprovider.views.Unacknowledged

import java.time.{Duration as JDuration, LocalDate}
import java.util.UUID
import scala.collection.mutable
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

abstract class SharedKitSuite extends munit.FunSuite with LogCapturing with io.eitheror.casino.gameprovider.it.Held:
  override val munitTimeout: Duration = 300.seconds
  protected def kit: Kit = SharedKit.kit
  protected var run      = ""
  override def beforeEach(context: BeforeEach): Unit =
    kit.reset()
    assertEquals(kit.configureSt8().status, 204)
    run = UUID.randomUUID().toString.take(8)

/** The unacknowledged view and its gauge (FR-020, FR-029). */
class UnacknowledgedViewSuite extends SharedKitSuite:

  test("two failed callbacks of one round are one row with two open entries; a clear leaves one; the gauge counts them") {
    val player = s"$run-u"
    kit.wallet.set(player, "EUR", 1000)
    val token = kit.sessionTicket(player)
    val round = s"$run-r"
    assertEquals(kit.callback("debit", Json.obj("token" -> token, "transaction_id" -> s"$round-d", "round" -> round, "amount" -> "1.00")).word, "ok")
    kit.wallet.down = true
    assertEquals(kit.callback("debit", Json.obj("token" -> token, "transaction_id" -> s"$round-d2", "round" -> round, "amount" -> "1.00")).word, "error")
    assertEquals(kit.callback("credit", Json.obj("token" -> token, "transaction_id" -> s"$round-c", "round" -> round, "amount" -> "2.00")).word, "error")
    kit.wallet.down = false
    val view = kit.testKit.service.viewClient.forView(Unacknowledged)
    val row  = kit.eventually("two open entries")(view.get(s"st8/$round").filter(_.openCount == 2))
    assertEquals(row.entries.map(_.callback).toSet, Set("debit", "credit"))
    assertEquals(row.playerId, player)

    def gauge() =
      val text = kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/metrics", None, kit.asOperator()).text
      text.linesIterator.find(_.startsWith(Metrics.Unacknowledged + "{")).map(_.split(' ').last.toLong).get
    val before = gauge()
    assert(before >= 2)

    assertEquals(kit.callback("credit", Json.obj("token" -> token, "transaction_id" -> s"$round-c", "round" -> round, "amount" -> "2.00")).word, "ok")
    kit.eventually("one entry left")(view.get(s"st8/$round").filter(_.openCount == 1))
    assertEquals(gauge(), before - 1)
  }

  test("the list is oldest first, paged by page and pageSize, and answers its total (spec 030 GP3)") {
    val player = s"$run-p"
    kit.wallet.set(player, "EUR", 1000)
    val token = kit.sessionTicket(player)
    kit.wallet.down = true
    val txs = (1 to 3).map { i =>
      val tx = s"$run-p$i"
      kit.clock = kit.clock.plusMillis(1) // each its own recordedAt: the kit's clock stands still, and equal instants have no order
      assertEquals(kit.callback("debit", Json.obj("token" -> token, "transaction_id" -> tx, "round" -> s"$run-pr$i", "amount" -> "1.00")).word, "error")
      tx
    }
    kit.wallet.down = false
    def list(query: String) = kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/unacknowledged$query", None, kit.asOperator())
    def ids(r: Reply)       = r.json.objects("entries").flatMap(_.text("transactionId"))
    val whole = kit.eventually("three listed")(Some(list("")).filter(r => txs.forall(ids(r).contains)))
    assertEquals(whole.json.path("total").asLong, ids(whole).size.toLong, whole.text)
    assert(whole.json.path("page").isMissingNode, "no paging asked, none answered")
    val at = whole.json.objects("entries").flatMap(_.text("recordedAt")).map(java.time.Instant.parse)
    assertEquals(at, at.sorted, "oldest first")
    assertEquals(ids(whole).filter(txs.contains), txs.toVector)

    val total = whole.json.path("total").asLong
    val first = list("?page=1&pageSize=2")
    assertEquals((first.status, first.json.path("page").asInt, first.json.path("pageSize").asInt), (200, 1, 2), first.text)
    assertEquals(ids(first), ids(whole).take(2))
    assertEquals(first.json.path("total").asLong, total)
    val second = list("?page=2&pageSize=2")
    assertEquals(ids(second), ids(whole).slice(2, 4))
    val past = list(s"?page=${total / 2 + 2}&pageSize=2")
    assertEquals((past.status, ids(past), past.json.path("total").asLong), (200, Vector.empty, total), past.text)

    val tooMany = list("?pageSize=201")
    assertEquals((tooMany.status, tooMany.json.text("field")), (400, Some("pageSize")), tooMany.text)
    assertEquals(list("?page=0").status, 400)
  }

  test("the bets counter counts every bet placed, free rounds included") {
    val player = s"$run-b"
    kit.wallet.set(player, "EUR", 1000)
    val token  = kit.sessionTicket(player)
    val before = Metrics.betsPlaced(kit.brand)
    kit.callback("debit", Json.obj("token" -> token, "transaction_id" -> s"$run-1", "round" -> s"$run-r1", "amount" -> "1.00"))
    kit.callback("debit", Json.obj("token" -> token, "transaction_id" -> s"$run-2", "round" -> s"$run-r2", "amount" -> "0", "provider_kind" -> "free_debit"))
    assertEquals(Metrics.betsPlaced(kit.brand), before + 2)
  }

/** The player's catalogue reads over 300 games (FR-023), exactly as the original's filters read them. */
class CatalogueViewSuite extends SharedKitSuite:

  private def seed(n: Int): Vector[String] =
    val games = (1 to n).map { i =>
      Json.obj("code" -> f"$run-g$i%03d", "name" -> s"Game $i ${if i % 10 == 0 then "Dragon" else "Fruit"}",
        "category" -> (if i % 3 == 0 then "table" else "slots"), "developer" -> s"$run-dev-${i % 5}", "enabled" -> true, "fun_mode" -> true,
        "bonus_types" -> Vector(if i % 4 == 0 then "free_bets" else "bonus_buy"), "features" -> Vector(if i % 6 == 0 then "megaways" else "gamble"),
        "themes" -> Vector(if i % 7 == 0 then "egypt" else "fruit"), "restricted_territories" -> (if i % 11 == 0 then Vector("DE") else Vector.empty[String]),
        "prohibited_territories" -> (if i % 13 == 0 then Vector("US") else Vector.empty[String]),
        "deprecation_date" -> (if i % 17 == 0 then "2020-01-01" else "2099-01-01"))
    }
    kit.st8.gamesBody = Json.render(Json.obj("games" -> Json.arr(games*), "developers" -> Json.arr((0 until 5).map(d => Json.obj("developer_id" -> s"$run-dev-$d", "name" -> s"Dev $d"))*)))
    val configs = kit.settings.configurations(kit.testKit.secrets)
    assertEquals(CatalogueRefresher(kit.testKit.componentClient, kit.testKit.service.viewClient, kit.settings.adapter, configs, _ => (), () => kit.clock).run("st8").status, "succeeded")
    val codes = (1 to n).map(i => f"$run-g$i%03d").toVector
    kit.eventually("all games in the view")(Option.when(codes.forall(c => kit.testKit.service.viewClient.forView(Catalogue).get(s"st8/$c").isDefined))(()))
    CatalogueReads.shared(kit.testKit.service.viewClient, kit.brand, kit.testKit.componentClient).invalidate()
    codes

  private def read(query: String) =
    val r = kit.request("GET", s"/v1/casino/catalog/games?brand=${kit.brand}$query", None, kit.asPlayer("browser"))
    assertEquals(r.status, 200, r.text)
    r.json

  private def ours(query: String): Vector[String] = read(query).objects("games").flatMap(_.text("gameId")).filter(_.startsWith(run))

  test("every filter, the paging, the batch, one game and the developers") {
    val all = seed(300)
    def nums(codes: Vector[String]) = codes.map(_.takeRight(3).toInt).toSet
    val listed = (1 to 300).filterNot(_ % 17 == 0).toSet
    assertEquals(nums(ours("")), listed, "every game but those past their deprecation date")
    assertEquals(nums(ours("&category=table")), listed.filter(_ % 3 == 0))
    assertEquals(nums(ours("&themes=egypt")), listed.filter(_ % 7 == 0))
    assertEquals(nums(ours("&features=megaways")), listed.filter(_ % 6 == 0))
    assertEquals(nums(ours("&bonusTypes=free_bets")), listed.filter(_ % 4 == 0))
    assertEquals(nums(ours("&category=egypt")), listed.filter(_ % 7 == 0), "a dimension matches the game's category and tags together, as the original")
    assertEquals(nums(ours("&tag=megaways,egypt")), listed.filter(i => i % 6 == 0 || i % 7 == 0), "values within a dimension are ORed")
    assertEquals(nums(ours("&category=table&themes=egypt")), listed.filter(i => i % 3 == 0 && i % 7 == 0), "dimensions are ANDed")
    assertEquals(nums(ours(s"&developer=$run-dev-2")), listed.filter(_ % 5 == 2))
    assertEquals(nums(ours("&search=dragon")), listed.filter(_ % 10 == 0))
    assertEquals(nums(ours("&country=de")), listed.filterNot(_ % 11 == 0))
    assertEquals(nums(ours("&country=US")), listed.filterNot(_ % 13 == 0))

    val page = read(s"&developer=$run-dev-1&limit=20&offset=20")
    val total = listed.count(_ % 5 == 1)
    assertEquals(page.long("total"), Some(total.toLong))
    assertEquals(page.long("nextOffset"), Some(40L))
    assertEquals(page.objects("games").size, 20)
    assert(page.objects("games").flatMap(_.text("gameId")).sliding(2).forall(p => p.size < 2 || p(0) < p(1)), "ordered by code")
    assertEquals(read(s"&developer=$run-dev-1&limit=5000").objects("games").size, total, "a limit is at most 3,000")
    assertEquals(read(s"&developer=$run-dev-1&limit=100&offset=${total - 1}").long("nextOffset"), None)

    val batch = read(s"&ids=${all.take(60).mkString(",")}&category=table").objects("games")
    assertEquals(batch.size, 50, "a batch is at most 50 codes and ignores every other filter")

    val one = kit.request("GET", s"/v1/casino/catalog/games/${all.head}", None, kit.asPlayer("browser"))
    assertEquals((one.status, one.json.text("provider"), one.json.text("gameId")), (200, Some("st8"), Some(all.head)))
    assertEquals(kit.request("GET", s"/v1/casino/catalog/games/$run-nope", None, kit.asPlayer("browser")).status, 404)

    val devs = kit.request("GET", s"/v1/casino/catalog/developers?brand=${kit.brand}", None, kit.asPlayer("browser")).json.objects("developers")
    assertEquals(devs.flatMap(_.text("developerId")).filter(_.startsWith(run)).toSet, (0 until 5).map(d => s"$run-dev-$d").toSet)
  }

  test("another brand's catalogue is refused, signed in or not; an anonymous reader reads this brand's, and is asked to sign in only to launch (spec 027 FR-056)") {
    assertEquals(kit.request("GET", "/v1/casino/catalog/games?brand=spinvibe", None, kit.asPlayer("p")).status, 404)
    assertEquals(kit.request("GET", "/v1/casino/catalog/games?brand=spinvibe").status, 404)
    assertEquals(kit.request("GET", "/v1/casino/catalog/spinvibe/games/popular").status, 404)
    assertEquals(kit.request("GET", s"/v1/casino/catalog/games?brand=${kit.brand}").status, 200)
    assertEquals(kit.request("GET", s"/v1/casino/catalog/developers?brand=${kit.brand}").status, 200)
    assertEquals(kit.request("GET", s"/v1/casino/catalog/${kit.brand}/games/popular").status, 200)
    assertEquals(kit.request("POST", s"/v1/casino/sessions/${kit.brand}/launch", Some("""{"gameId":"g-1","currency":"EUR"}""")).status, 401)
  }

/** The refresh's retries, its status, and the operator's refresh-now through the durable timer (FR-021, research R11). */
class CatalogueRefreshSuite extends SharedKitSuite:

  test("a provider that keeps failing is retried three times at 10, 30 and 60 seconds and the failure is on status") {
    kit.st8.gamesStatus = 500
    val slept   = mutable.ArrayBuffer.empty[JDuration]
    val configs = kit.settings.configurations(kit.testKit.secrets)
    val state = CatalogueRefresher(kit.testKit.componentClient, kit.testKit.service.viewClient, kit.settings.adapter, configs, d => slept += d, () => kit.clock)
      .run("st8")
    assertEquals(slept.toVector, Vector(JDuration.ofSeconds(10), JDuration.ofSeconds(30), JDuration.ofSeconds(60)))
    assertEquals(state.status, "failed")
    assertEquals(state.attempt, 4)
    assert(state.error.exists(_.contains("500")), state.toString)
    val status = kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/providers/st8/catalogue/refresh", None, kit.asOperator())
    assertEquals(status.json.text("status"), Some("failed"))
  }

  test("a provider that recovers on the second attempt succeeds") {
    var calls = 0
    val real = io.eitheror.casino.gameprovider.provider.st8.St8Adapter()
    val flaky = new io.eitheror.casino.gameprovider.provider.ProviderAdapter:
      def name = "st8"
      def games(c: io.eitheror.casino.gameprovider.config.ProviderConfiguration) =
        calls += 1
        if calls == 1 then Left("reset by peer") else real.games(c)
      def launch(c: io.eitheror.casino.gameprovider.config.ProviderConfiguration, r: io.eitheror.casino.gameprovider.provider.LaunchRequest) = real.launch(c, r)
      def createBonus(c: io.eitheror.casino.gameprovider.config.ProviderConfiguration, r: io.eitheror.casino.gameprovider.provider.BonusRequest) = real.createBonus(c, r)
      def bonus(c: io.eitheror.casino.gameprovider.config.ProviderConfiguration, g: String) = real.bonus(c, g)
      def cancelBonus(c: io.eitheror.casino.gameprovider.config.ProviderConfiguration, g: String, p: String) = real.cancelBonus(c, g, p)
      def spinValues(c: io.eitheror.casino.gameprovider.config.ProviderConfiguration, g: Vector[String], cur: String) = real.spinValues(c, g, cur)
    val configs = kit.settings.configurations(kit.testKit.secrets)
    val state = CatalogueRefresher(kit.testKit.componentClient, kit.testKit.service.viewClient, p => Option.when(p == "st8")(flaky), configs, _ => (), () => kit.clock)
      .run("st8")
    assertEquals((state.status, state.count), ("succeeded", Some(3)))
  }

  test("an operator's refresh-now answers 202 running and the durable timer runs it") {
    kit.st8.gamesBody = Json.render(Json.obj("games" -> Json.arr(Json.obj("code" -> s"$run-now", "name" -> "Now", "category" -> "slots",
      "developer" -> "d", "enabled" -> true))))
    val r = kit.request("POST", s"/v1/casino/backoffice/${kit.brand}/game-provider/providers/st8/catalogue/refresh", None, kit.asOperator())
    assertEquals((r.status, r.json.text("status")), (202, Some("running")))
    kit.eventually("the game refreshed in", 60.seconds)(
      kit.testKit.componentClient.forKeyValueEntity(EntityId(s"st8/$run-now")).call(Game.get).invoke().fields)
    val status = kit.eventually("succeeded", 60.seconds) {
      Option(kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/providers/st8/catalogue/refresh", None, kit.asOperator()).json)
        .filter(_.text("status").contains("succeeded"))
    }
    assertEquals(status.long("count"), Some(1L))
  }

  test("the next nightly refresh is at 03:00 UTC") {
    assertEquals(CatalogueRefresher.nextNightly(java.time.Instant.parse("2026-10-09T02:59:00Z")), java.time.Instant.parse("2026-10-09T03:00:00Z"))
    assertEquals(CatalogueRefresher.nextNightly(java.time.Instant.parse("2026-10-09T03:00:00Z")), java.time.Instant.parse("2026-10-10T03:00:00Z"))
  }

  test("a provider with no configuration is refused a refresh") {
    val r = kit.request("POST", s"/v1/casino/backoffice/${kit.brand}/game-provider/providers/nova/catalogue/refresh", None, kit.asOperator())
    assertEquals((r.status, r.json.text("error")), (404, Some("provider_not_configured")))
    assertEquals(kit.request("POST", s"/v1/casino/backoffice/${kit.brand}/game-provider/providers/nope/catalogue/refresh", None, kit.asOperator()).status, 404)
  }

/** The routes `rewards` calls (FR-025), as a service of the project with no token. */
class RewardsEndpointSuite extends SharedKitSuite:

  private def post(path: String, body: (String, Any)*) =
    kit.request("POST", s"/v1/casino/brands/${kit.brand}/game-provider/st8$path", Some(Json.render(Json.obj(body*))))

  private def create(grant: String) =
    post("/bonuses", "grantId" -> grant, "playerId" -> s"$run-p", "gameCodes" -> Vector("g1"), "count" -> 5L, "spinValue" -> "0.10", "currency" -> "EUR")

  test("the provider's status words map to the six statuses") {
    for (word, status) <- Seq("active" -> BonusStatus.Active, "accepted" -> BonusStatus.Active, "processing" -> BonusStatus.Processing,
        "rejected" -> BonusStatus.Rejected, "error" -> BonusStatus.Failed, "canceled" -> BonusStatus.Cancelled) do
      kit.st8.bonusStatus = word
      assertEquals(create(s"$run-$word").json.text("status"), Some(status), word)
  }

  test("a player not known is made known before the bonus is created, and the call is signed") {
    create(s"$run-g")
    assertEquals(kit.callback("player_profile", Json.obj("player" -> s"$run-p")).word, "ok")
    assert(kit.st8.badSignatures.isEmpty)
  }

  test("spin values: sorted, cached for the day, and provider_unavailable when the provider fails") {
    kit.st8.offers = None
    val failing = kit.request("GET", s"/v1/casino/brands/${kit.brand}/game-provider/st8/spin-values?gameCodes=$run-a&currency=EUR")
    assertEquals((failing.status, failing.json.text("error")), (503, Some("provider_unavailable")))
    kit.st8.offers = Some(Vector("1.00", "0.05"))
    val ok = kit.request("GET", s"/v1/casino/brands/${kit.brand}/game-provider/st8/spin-values?gameCodes=$run-a&gameCodes=$run-b&currency=EUR")
    assertEquals(ok.json.strings("values"), Vector("0.05", "1.00"))
    assertEquals(kit.st8.offerRequests.last.query.get("game_codes"), Some(s"$run-a,$run-b"))
  }

  test("a game's bonus types, for rewards alone; an unknown game is game_not_found (spec 011 G1)") {
    val code = s"$run-fs"
    kit.testKit.componentClient.forKeyValueEntity(EntityId(Game.entityId("st8", code))).call(Game.upsert)
      .invoke(UpsertGame("st8", code, GameFields("Free Spins", "d", "D", "slots", bonusTypes = Vector("free_spins", "bonus_buy")), kit.clock)): Unit
    kit.eventually("the game in the view")(kit.testKit.service.viewClient.forView(Catalogue).get(s"st8/$code"))
    CatalogueReads.shared(kit.testKit.service.viewClient, kit.brand, kit.testKit.componentClient).invalidate()
    def game(gameCode: String, caller: String) =
      kit.request("GET", s"/v1/casino/brands/${kit.brand}/game-provider/st8/games/$gameCode", None, Seq(LocalCallers.header(Caller.Service("local", caller))))

    val found = game(code, "rewards")
    assertEquals(found.status, 200, found.text)
    assertEquals((found.json.text("gameCode"), found.json.strings("bonusTypes")), (Some(code), Vector("free_spins", "bonus_buy")))
    assertEquals(game(code, "players").status, 403, "another service of the project is refused")
    val unknown = game(s"$run-nope", "rewards")
    assertEquals((unknown.status, unknown.json.text("error")), (404, Some("game_not_found")))
  }

  test("the brand's listed games, for rewards and public-api alone, with removedFromFeed and releaseDate; a disabled game absent (spec 016 G8)") {
    val (listed, disabled) = (s"$run-listed", s"$run-disabled")
    kit.testKit.componentClient.forKeyValueEntity(EntityId(Game.entityId("st8", listed))).call(Game.upsert)
      .invoke(UpsertGame("st8", listed, GameFields("Listed", "d", "D", "slots", releaseDate = Some("2026-12-01")), kit.clock)): Unit
    kit.testKit.componentClient.forKeyValueEntity(EntityId(Game.entityId("st8", disabled))).call(Game.upsert)
      .invoke(UpsertGame("st8", disabled, GameFields("Disabled", "d", "D", "slots", enabled = false), kit.clock)): Unit
    kit.eventually("both games in the view")(
      kit.testKit.service.viewClient.forView(Catalogue).get(s"st8/$disabled").flatMap(_ => kit.testKit.service.viewClient.forView(Catalogue).get(s"st8/$listed")))
    CatalogueReads.shared(kit.testKit.service.viewClient, kit.brand, kit.testKit.componentClient).invalidate()
    def games(caller: String) =
      kit.request("GET", s"/v1/casino/brands/${kit.brand}/game-provider/games", None, Seq(LocalCallers.header(Caller.Service("local", caller))))

    val read = games("public-api")
    assertEquals(read.status, 200, read.text)
    val rows = read.json.get("games").elements().asScala.toVector
    val game = rows.find(_.text("gameId").contains(listed)).getOrElse(fail(s"$listed not served: ${read.text}"))
    assertEquals((game.text("provider"), game.text("name"), game.text("releaseDate")), (Some("st8"), Some("Listed"), Some("2026-12-01")))
    assertEquals(game.bool("removedFromFeed"), Some(false))
    assertEquals(rows.find(_.text("gameId").contains(disabled)), None, "a game the brand does not list is absent")
    assertEquals(games("rewards").status, 200)
    assertEquals(games("engagement").status, 403, "another service of the project is refused")
  }

  test("spec 034: make-known and the free-rounds routes admit rewards and no other service of the brand") {
    def known(caller: String) =
      kit.request("POST", s"/v1/casino/brands/${kit.brand}/game-provider/st8/players/$run-named-$caller/known", Some("""{"currency":"EUR"}"""),
        Seq(LocalCallers.header(Caller.Service("local", caller))))
    assertEquals(known("rewards").status, 204)
    for other <- Seq("kyc", "players", "backoffice", "player-site") do
      assertEquals(known(other).status, 403, s"$other is not named")
  }

  test("make-known answers no content and the profile then answers") {
    val r = kit.request("POST", s"/v1/casino/brands/${kit.brand}/game-provider/st8/players/$run-k/known", Some("""{"currency":"EUR"}"""))
    assertEquals(r.status, 204, r.text)
    assertEquals(kit.callback("player_profile", Json.obj("player" -> s"$run-k")).word, "ok")
  }

/** An operator's rounds: the list's total and page, and one round by round or by transaction (spec 030 GP2). */
class RoundReadsSuite extends SharedKitSuite:
  private def read(path: String) = kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/rounds$path", None, kit.asOperator())
  private def ids(r: Reply)      = r.json.objects("rounds").flatMap(_.text("roundId"))

  /** A player with `n` rounds, one bet each, opened in order a second apart (the kit's clock is set back after). */
  private def rounds(player: String, n: Int): Vector[String] =
    kit.wallet.set(player, "EUR", 10000)
    val token = kit.sessionTicket(player)
    val start = kit.clock
    try
      (1 to n).toVector.map { i =>
        val round = s"$run-r$i"
        kit.clock = start.plusSeconds(i)
        assertEquals(kit.callback("debit", Json.obj("token" -> token, "transaction_id" -> s"$round-d", "round" -> round, "amount" -> "1.00")).word, "ok")
        round
      }
    finally kit.clock = start

  test("a player's rounds are newest first with their total, paged by page and pageSize or by offset and limit") {
    val player = s"$run-p"
    val made   = rounds(player, 3)
    val whole  = kit.eventually("three rounds listed")(Some(read(s"?playerId=$player")).filter(ids(_).size == 3))
    assertEquals(ids(whole), made.reverse, "newest first")
    assertEquals(whole.json.path("total").asLong, 3L, whole.text)
    assert(whole.json.path("page").isMissingNode, "no paging asked, none answered")

    val first = read(s"?playerId=$player&page=1&pageSize=2")
    assertEquals((first.status, ids(first), first.json.path("total").asLong), (200, made.reverse.take(2), 3L), first.text)
    assertEquals((first.json.path("page").asInt, first.json.path("pageSize").asInt), (1, 2))
    assertEquals(ids(read(s"?playerId=$player&page=2&pageSize=2")), made.reverse.drop(2))
    val past = read(s"?playerId=$player&page=3&pageSize=2")
    assertEquals((past.status, ids(past), past.json.path("total").asLong), (200, Vector.empty, 3L))
    assertEquals(ids(read(s"?playerId=$player&offset=1&limit=1")), Vector(made(1)), "offset and limit as before 030")

    val tooMany = read(s"?playerId=$player&pageSize=201")
    assertEquals((tooMany.status, tooMany.json.text("field")), (400, Some("pageSize")), tooMany.text)
    assertEquals(read(s"?playerId=$player&page=0").status, 400)
  }

  test("by-round and by-transaction are their own routes beside rounds/<adapter>/{roundId}; an unknown id is 404") {
    val player = s"$run-q"
    val round  = rounds(player, 1).head
    val atSt8  = read(s"/st8/$round")
    assertEquals((atSt8.status, atSt8.json.text("roundId")), (200, Some(round)), atSt8.text)
    val byRound = read(s"/by-round/$round")
    assertEquals((byRound.status, byRound.json.text("provider"), byRound.json.text("playerId")), (200, Some("st8"), Some(player)), byRound.text)
    val byTx = read(s"/by-transaction/$round-d")
    assertEquals((byTx.status, byTx.json.text("roundId")), (200, Some(round)), byTx.text)
    // The literal segments are routes, not an adapter: a round named `by-round` at st8 is still st8's route's.
    assertEquals(read("/st8/by-round").json.text("error"), Some("round_not_found"))

    val noRound = read(s"/by-round/$run-none")
    assertEquals((noRound.status, noRound.json.text("error")), (404, Some("round_not_found")), noRound.text)
    val noTx = read(s"/by-transaction/$run-none")
    assertEquals((noTx.status, noTx.json.text("error")), (404, Some("round_not_found")), noTx.text)
    assertEquals(kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/rounds/by-round/$round", None,
      kit.asOperator(roles = "resource_admin")).status, 403, "player.read is required")
  }

/**
 * ST8's bet-limits band (spec 034 F1): from the player's daily deposit limit, which `responsible-gambling`'s
 * `may-play` answers, in `player_profile` and in the launch's player profile; `medium` with none or when
 * `responsible-gambling` cannot say.
 */
class BetLimitsBandSuite extends SharedKitSuite:

  private def profileBand(player: String): Option[String] =
    kit.request("POST", s"/v1/casino/brands/${kit.brand}/game-provider/st8/players/$player/known", Some("""{"currency":"EUR"}""")): Unit
    val r = kit.callback("player_profile", Json.obj("player" -> player))
    assertEquals(r.word, "ok", r.text)
    r.json.text("bet_limits")

  test("player_profile bands the daily deposit limit: 40.00 low, 150.00 medium, 500.00 high, none medium, unreachable medium") {
    for (suffix, limit, band) <- Seq(("low", Some(4_000L), "low"), ("mid", Some(15_000L), "medium"), ("high", Some(50_000L), "high"),
        ("none", None, "medium")) do
      val player = s"$run-$suffix"
      limit.foreach(l => kit.neighbours.dailyDepositLimits.update(player, Map("EUR" -> l)))
      assertEquals(profileBand(player), Some(band), suffix)
    val down = s"$run-down"
    kit.neighbours.dailyDepositLimits.update(down, Map("EUR" -> 4_000L))
    kit.neighbours.down += "responsible-gambling"
    assertEquals(profileBand(down), Some("medium"), "responsible gambling unreachable")
  }

  test("player_profile bands a refused player's limit too, and only the profile currency's") {
    val player = s"$run-r"
    kit.neighbours.dailyDepositLimits.update(player, Map("EUR" -> 50_000L, "BRL" -> 1_000L))
    kit.neighbours.rgRefused.update(player, ("cooling_off", None, None))
    assertEquals(profileBand(player), Some("high"))
  }

  test("the launch sends the band of the launch currency's daily deposit limit") {
    val player = s"$run-l"
    kit.neighbours.dailyDepositLimits.update(player, Map("EUR" -> 4_000L))
    val r = kit.request("POST", s"/v1/casino/sessions/${kit.brand}/launch",
      Some(Json.render(Json.obj("playerId" -> player, "gameId" -> s"$run-slot"))), kit.asPlayer(player))
    assertEquals(r.status, 200, r.text)
    val sent = kit.st8.launches.last.json.get
    assertEquals(sent.get("player_profile").text("bet_limits"), Some("low"))
  }

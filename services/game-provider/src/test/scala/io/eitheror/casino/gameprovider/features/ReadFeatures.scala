package io.eitheror.casino.gameprovider.features

import io.eitheror.casino.contract.facts.PlayerRegistered
import io.eitheror.casino.gameprovider.Json.*
import io.eitheror.casino.gameprovider.players.PlayerStatus

/** features/game-provider/reads.feature (US6, FR-016 to FR-018). */
class ReadFeatures extends ProviderFeatures("reads.feature"):

  sessionTicketSteps()

  // ── An operator's rounds by round and by transaction (spec 030 GP2) ─────────────────────────────

  private def operatorRead(path: String): Unit =
    last = kit.request("GET", s"/v1/casino/backoffice/${kit.brand}/game-provider/rounds/$path", None, kit.asOperator())

  Given("a round of a player at one of the brand's game providers") { () =>
    // `acme`, the brand's second provider, so the read cannot be st8's by default.
    assertEquals(kit.configureAcme().status, 204)
    token = kit.sessionTicket(player, provider = "acme")
    kit.wallet.set(player, currency, 10000)
    last = kit.callback("debit", json("token" -> token, "transaction_id" -> id("bet"), "round" -> id("round"), "amount" -> "1.00",
      "currency" -> currency), path = Some(s"/v1/casino/brands/${kit.brand}/acme/debit"))
    answered("ok")
  }

  When("an operator reads the round by its id, naming no game provider") { () => operatorRead(s"by-round/${id("round")}") }

  Then("the round is answered with its player and its game provider") { () =>
    assertEquals(last.status, 200, last.text)
    assertEquals((last.json.text("roundId"), last.json.text("playerId"), last.json.text("provider")), (Some(id("round")), Some(player), Some("acme")))
  }

  Given("a round of a player with a bet and a win") { () =>
    token = kit.sessionTicket(player)
    kit.wallet.set(player, currency, 10000)
    debit("bet", "1.00", "round"); answered("ok")
    credit("win", "2.50", Some("round")); answered("ok")
  }

  When("an operator reads the round by the id of its win") { () => operatorRead(s"by-transaction/${id("win")}") }

  Then("the round is answered with its player") { () =>
    assertEquals(last.status, 200, last.text)
    assertEquals((last.json.text("roundId"), last.json.text("playerId")), (Some(id("round")), Some(player)))
    assertEquals(last.json.objects("transactions").flatMap(_.text("transactionId")).toSet, Set(id("bet"), id("win")))
  }

  Given("a player with a session ticket for a wallet in {string} and a real balance of {string}") { (cur: String, amount: String) =>
    currency = cur
    token = kit.sessionTicket(player, currency = cur)
    kit.wallet.set(player, cur, minor(amount))
  }

  When("the game provider asks the balance with the session ticket") { () =>
    kit.wallet.set(player, currency, 9000, 525)
    last = kit.callback("balance", json("token" -> token, "player" -> player, "currency" -> currency))
  }

  Then("it is answered {string} with real plus restricted balance to two decimals and the currency") { (word: String) =>
    answeredWithBalance(word, "95.25")
    assertEquals(last.json.text("currency"), Some(currency))
  }

  Given("a player who has launched a game before") { () =>
    kit.sessionTicket(player): Unit
    kit.wallet.set(player, currency, 4200)
  }

  When("the game provider asks the balance with the player id and no session ticket") { () =>
    last = kit.callback("balance", json("player" -> player, "currency" -> currency))
  }

  Then("the player is resolved by id") { () => answered("ok") }

  Then("the balance is answered") { () => answeredWithBalance("ok", render(balance)) }

  Given("a registered player who has never launched a game") { () =>
    kit.publishPlayers(PlayerRegistered(player, kit.clock, None, None, None, Some("mt"), Some("EUR"), None, kit.clock))
    kit.eventually("the registration in the view")(kit.testKit.service.viewClient.forView(PlayerStatus).get(player))
    kit.neighbours.profiles.update(player, io.eitheror.casino.gameprovider.it.FakeNeighbours.Profile("EUR", "mt", "1991-02-03", "2026-03-04T15:16:17Z"))
    // spec 034 F1: a daily deposit limit of 500.00, which responsible gambling's may-play answers: banded high
    kit.neighbours.dailyDepositLimits.update(player, Map("EUR" -> 50_000L))
  }

  When("the game provider asks their player profile") { () => last = kit.callback("player_profile", json("player" -> player)) }

  Then("it is answered {string} with their id, the brand's jurisdiction, their default currency, their registration country and date, their date of birth, and a bet limits band from their daily deposit limit") {
    (word: String) =>
      answered(word)
      val a = last.json
      assertEquals(a.text("id"), Some(player))
      assertEquals(a.text("jurisdiction"), Some("MT"), "the brand's, from its configuration, not the original's constant CW")
      assertEquals(a.text("default_currency"), Some("EUR"))
      assertEquals(a.text("reg_country"), Some("MT"))
      assertEquals(a.text("reg_date"), Some("2026-03-04"))
      assertEquals(a.text("birth_date"), Some("1991-02-03"))
      assertEquals(a.text("bet_limits"), Some("high"), "banded from the daily deposit limit of 500.00 (more than 200: high)")
  }

  // ── Spec 034 FR-018: the profile from `players`' game-profile, which names the game provider alone ──

  Given("a registered player with a default currency, a country, a date of birth and a time of registration") { () =>
    kit.publishPlayers(PlayerRegistered(player, kit.clock, None, None, None, Some("br"), Some("BRL"), None, kit.clock))
    kit.eventually("the registration in the view")(kit.testKit.service.viewClient.forView(PlayerStatus).get(player))
    kit.neighbours.profiles.update(player, io.eitheror.casino.gameprovider.it.FakeNeighbours.Profile("BRL", "br", "1988-07-09", "2026-05-06T07:08:09Z"))
  }

  Then("it is answered {string} with those fields, read from the brand's player records as the game provider") { (word: String) =>
    answered(word)
    val a = last.json
    assertEquals((a.text("default_currency"), a.text("reg_country"), a.text("birth_date"), a.text("reg_date")),
      (Some("BRL"), Some("BR"), Some("1988-07-09"), Some("2026-05-06")))
    val asked = kit.neighbours.received.filter(_.method == "GET").map(_.path).filter(_.contains(s"/players/$player/"))
    assertEquals(asked, Vector(io.eitheror.casino.gameprovider.clients.NeighbourPaths.profile(kit.brand, player)))
    assert(asked.forall(_.endsWith("/game-profile")), asked.mkString(", "))
  }

  // The route's audience is `players`' to hold: its SmokeSuite calls it as `game-provider` (served) and as
  // `kyc` (403). Here: the provider asked only the route that names it, never the operator's `…/profile`,
  // which no service is admitted to.
  Then("any other part of the brand asking the player records for them is refused") { () =>
    assert(!kit.neighbours.received.exists(_.path.endsWith(s"/players/$player/profile")),
      "the provider asked the operator's profile route")
  }

  Given("an unknown player id") { () => kit.neighbours.unknown += player }

  When("the game provider asks the player profile for it") { () => last = kit.callback("player_profile", json("player" -> player)) }

  Then("it is answered {string}") { (word: String) => answered(word) }

  When("the game provider debits a buyin of {string} under transaction id {string}") { (amount: String, tx: String) =>
    last = kit.callback("buyin", json("player" -> player, "token" -> token, "transaction_id" -> id(tx), "amount" -> amount, "currency" -> currency))
  }

  Then("a bet keyed {string} is placed") { (tx: String) =>
    assertEquals(kit.wallet.openBets(player, currency).map(_.key), Vector(id(tx)))
  }

  When("the game provider credits {string} outside any round under transaction id {string}") { (amount: String, tx: String) =>
    last = kit.callback("payout", json("player" -> player, "token" -> token, "transaction_id" -> id(tx), "amount" -> amount, "currency" -> currency))
  }

  Then("a provider credit keyed {string} is made") { (tx: String) =>
    assertEquals(kit.wallet.calls("provider-credits").flatMap(_.json).flatMap(_.text("key")), Vector(id(tx)))
  }

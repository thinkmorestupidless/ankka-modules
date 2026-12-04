package io.eitheror.casino.players.features

import io.eitheror.casino.players.Json
import io.eitheror.casino.players.Json.*
import io.eitheror.casino.players.it.Reply
import io.eitheror.casino.players.player.{PlayerEntity, PlayerState}

import java.time.Duration
import java.util.concurrent.ThreadLocalRandom

/**
 * features/players/caller-address.feature (spec 034 FR-012, research R12): the address registration, sign-in and the
 * geo lookup use is the last `X-Forwarded-For` entry, the one ankka's edge appends; `X-Real-IP` is believed only from
 * the brand's own `player-site` (or a local caller), `X-Test-IP` only on an installation marked for tests.
 */
class CallerAddressFeatures extends PlayersFeatures("caller-address.feature"):
  protected def pending = Map.empty

  private var edge    = ""   // the address the platform's edge saw
  private var written = ""   // an address the caller wrote into the request
  private var test    = ""   // the test address
  private var stated  = ""   // the visitor's address a request states
  private var reply: Reply = null
  private var playerId = ""
  private var country: Option[String] = None

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    edge = ""; written = ""; test = ""; stated = ""; reply = null; playerId = ""; country = None

  /** An address of `prefix`, unique to the run (the geo lookup caches per address), that the fake geo resolves to `in`. */
  private def address(prefix: String, in: Option[String] = None): String =
    val ip = s"$prefix.${ThreadLocalRandom.current().nextInt(1, 255)}"
    in.foreach(kit.geo.countries.put(ip, _))
    ip

  private def gateway: Seq[(String, String)] = kit.asVisitor

  /** A registration with the given caller and headers; the player's state once it answered 201. */
  private def register(caller: Seq[(String, String)], headers: (String, String)*): PlayerState =
    val email = s"ca-${ThreadLocalRandom.current().nextLong(1L << 40)}@example.test"
    reply = kit.json("POST", kit.playerPath("/register"), Json.obj("email" -> email, "password" -> "Passw0rd!", "currency" -> "EUR"),
      caller ++ headers)
    assertEquals(reply.status, 201, reply.text)
    playerId = reply.str("playerId")
    player

  private def player: PlayerState = kit.components.forEventSourcedEntity(PlayerEntity.id(playerId)).call(PlayerEntity.get).invoke()

  private def networkAddress: Option[String] = player.registration.networkAddress.map(_.reveal)

  Given("brand {string}") { (slug: String) => assertEquals(kit.slug, slug) }

  // ── the test address ────────────────────────────────────────────────────────────────────────────

  Given("an installation that takes real money") { () =>
    kit.rewire(kit.settings.copy(realMoney = true, trustTestAddress = false))
  }

  Given("an installation marked for tests") { () =>
    kit.rewire(kit.settings.copy(realMoney = false, trustTestAddress = true))
  }

  When("a caller sends a test address with a request") { () =>
    edge = address("198.51.100")
    test = address("203.0.113")
    register(gateway, "x-test-ip" -> test, "x-forwarded-for" -> edge): Unit
  }

  Then("the caller's address is the one the platform's edge saw") { () => assertEquals(networkAddress, Some(edge)) }

  Then("the caller's address is the test address") { () => assertEquals(networkAddress, Some(test)) }

  // ── several hops ────────────────────────────────────────────────────────────────────────────────

  Given("a request whose forwarded addresses begin with one the caller wrote") { () =>
    written = address("203.0.113")
    edge = address("198.51.100")
  }

  When("the caller's address is read") { () =>
    register(gateway, "x-forwarded-for" -> s"$written, 192.0.2.9, $edge"): Unit
  }

  Then("it is the entry the platform's edge added") { () => assertEquals(networkAddress, Some(edge)) }

  // ── a forged address and the country ───────────────────────────────────────────────────────────

  Given("a caller in a country the brand does not allow") { () =>
    edge = address("198.51.100", Some("ZA"))
  }

  When("they register with a forged forwarded address in a country the brand allows") { () =>
    written = address("203.0.113", Some("GB"))
    country = register(gateway, "x-forwarded-for" -> s"$written, $edge", "x-real-ip" -> written).registration.networkCountry
  }

  When("they sign in with a forged forwarded address in a country the brand allows") { () =>
    val (email, id) = kit.activePlayer()
    playerId = id
    written = address("203.0.113", Some("GB"))
    kit.advance(Duration.ofMinutes(1))
    reply = kit.json("POST", kit.playerPath("/login"), Json.obj("email" -> email, "password" -> "Passw0rd!"),
      gateway ++ Seq("x-forwarded-for" -> s"$written, $edge", "x-real-ip" -> written))
    assertEquals(reply.status, 200, reply.text)
    country = player.devices.maxByOption(_.lastSeenAt).flatMap(_.country)
  }

  When("they ask where they are with a forged forwarded address in a country the brand allows") { () =>
    written = address("203.0.113", Some("GB"))
    reply = kit.request("GET", "/v1/casino/geo/lookup", None, gateway ++ Seq("x-forwarded-for" -> s"$written, $edge", "x-real-ip" -> written))
    assertEquals(reply.status, 200, reply.text)
    country = Option(reply.json.get("country")).filterNot(_.isNull).map(_.asText)
  }

  Then("the country used is that of the address the platform's edge saw") { () => assertEquals(country, Some("ZA")) }

  // ── who may state the visitor's address ─────────────────────────────────────────────────────────

  Given("a request stating the visitor's address") { () =>
    stated = address("203.0.113")
    edge = address("198.51.100")
  }

  When("it arrives from the brand's player site") { () =>
    register(Seq(kit.serviceToken("player-site", project = kit.slug)), "x-real-ip" -> stated, "x-forwarded-for" -> edge): Unit
  }

  When("it arrives from a caller outside the brand") { () =>
    register(gateway, "x-real-ip" -> stated, "x-forwarded-for" -> edge): Unit
  }

  When("it arrives from another part of the brand") { () =>
    register(Seq(kit.serviceToken("kyc", project = kit.slug)), "x-real-ip" -> stated, "x-forwarded-for" -> edge): Unit
  }

  Then("the caller's address is the stated address") { () => assertEquals(networkAddress, Some(stated)) }

  // "the one the platform's edge saw" is the step above, shared with the first scenario.

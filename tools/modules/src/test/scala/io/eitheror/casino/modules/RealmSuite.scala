package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import com.fasterxml.jackson.databind.node.ObjectNode
import com.thinkmorestupidless.ankka.testkit.GherkinSuite

/**
 * The realms' sign-in protection (spec 034 FR-014, research R14): the two realm files carry it, and
 * `Realm.ensure` brings a realm that exists to it, once. Binds `features/brands/access.feature`'s three
 * realm scenarios, over `InMemoryRealms`; the file's other scenarios are the contract's `AccessFeatures`.
 * What these do not show is Keycloak refusing the sixth sign-in: that is Keycloak's, for these settings.
 */
class RealmSuite extends GherkinSuite("features/brands/access.feature"):

  private val Contract = "the contract's AccessFeatures (contract/src/test/…/steps/AccessFeatures.scala)"

  override protected def ranElsewhere: Map[String, String] = Vector(
    "a player who signed in at their brand is served there and refused at another brand",
    "an operator is refused at a brand their roles do not name however they signed in",
    "one part of a brand is admitted to another by its identity with no sign-in",
    "the shared payments is admitted to the deposit the brand allowed it",
    "the shared payments is refused anything the brand did not allow it",
    "a public action is served with no sign-in",
    "a payment provider's webhook is served only when its signature verifies",
    "a registration is reported to the brand's player records and to no other part of the brand",
    "a brand refuses to answer about any brand but its own",
    "one part of a brand is refused by a part that does not name it",
    "a part of a brand that faces the internet is refused the wallet's service routes with no sign-in",
    "no service route admits a caller for being part of the brand alone",
    "a service route nothing calls admits no part of the brand"
  ).map(_ -> Contract).toMap

  private val mapper = ObjectMapper()
  private val root   = Fixtures.root

  /** The settings #890 converges, as the original's realm-sync sends them. */
  private val Protection: Vector[(String, String)] = Vector(
    "bruteForceProtected" -> "true", "permanentLockout" -> "false", "failureFactor" -> "5", "waitIncrementSeconds" -> "60",
    "maxFailureWaitSeconds" -> "900", "maxDeltaTimeSeconds" -> "43200", "minimumQuickLoginWaitSeconds" -> "60",
    "quickLoginCheckMilliSeconds" -> "1000", "eventsEnabled" -> "true", "eventsExpiration" -> "7776000")

  private val NinetyDays = 90L * 24 * 3600

  private def brandRealm(slug: String): String =
    Realm.withPlayers(Realm.render(Realm.template(root), slug, s"https://$slug.example"), None, Map.empty)

  private def ensure(realms: InMemoryRealms, slug: String = "goldvibe"): Vector[String] =
    Realm.ensure(realms, slug, brandRealm(slug), Some(Realm.operators(root)))

  private def settings(realms: InMemoryRealms, realm: String): JsonNode =
    mapper.readTree(realms.realmSettings(realm).getOrElse(fail(s"no realm $realm")))

  /** A realm as it was imported before spec 034: `json` without any of the protection's keys. */
  private def withoutProtection(json: String): String =
    val node = mapper.readTree(json).asInstanceOf[ObjectNode]
    Protection.foreach((k, _) => node.remove(k))
    node.remove("adminEventsEnabled")
    mapper.writeValueAsString(node)

  private def protectedAgainstGuessing(s: JsonNode, failures: Int): Unit =
    assert(s.path("bruteForceProtected").asBoolean(false), "bruteForceProtected")
    assertEquals(s.path("failureFactor").asInt(), failures, "locked out at the fifth failure")
    assert(!s.path("permanentLockout").asBoolean(true), "the lockout is for a time, not for ever")
    assertEquals(s.path("maxFailureWaitSeconds").asInt(), 900, "for at most fifteen minutes")

  private def keepsSignInsNinetyDays(s: JsonNode): Unit =
    assert(s.path("eventsEnabled").asBoolean(false), "eventsEnabled")
    assertEquals(s.path("eventsExpiration").asLong(), NinetyDays)

  // ── the realm files ──────────────────────────────────────────────────────

  test("the operators' realm file carries the original's lockout and keeps sign-in and admin events for ninety days") {
    val file = mapper.readTree(Realm.operators(root))
    Protection.foreach((k, v) => assertEquals(file.path(k).asText(), v, k))
    assert(file.path("adminEventsEnabled").asBoolean(false), "adminEventsEnabled")
  }

  test("the brand realm template keeps sign-in events for ninety days, beside the lockout it already had") {
    val file = mapper.readTree(Realm.template(root))
    assertEquals(file.path("eventsExpiration").asLong(), NinetyDays)
    assert(file.path("bruteForceProtected").asBoolean(false))
    assertEquals(file.path("failureFactor").asInt(), 5)
  }

  // ── Realm.ensure on realms that exist ────────────────────────────────────

  /** The settings that differ from Keycloak's defaults, which a realm made without them has. */
  private val FromDefaults = Vector("bruteForceProtected" -> "true", "failureFactor" -> "5", "eventsEnabled" -> "true", "eventsExpiration" -> "7776000")

  test("a realm made without the settings is given each that differs, one update per realm, one line per key") {
    val realms = InMemoryRealms()
    realms.importRealm(withoutProtection(Realm.operators(root)))
    realms.importRealm(withoutProtection(brandRealm("goldvibe")))
    val made = ensure(realms)
    for realm <- Vector("eitheror", "casino-goldvibe") do
      assertEquals(made.filter(_.startsWith(s"realm $realm:")), FromDefaults.map((k, v) => s"realm $realm: $k set to $v"))
    assertEquals(realms.updates.toMap.get("eitheror"),
      Some("""{"bruteForceProtected":true,"failureFactor":5,"eventsEnabled":true,"eventsExpiration":7776000}"""))
    assertEquals(realms.calls.count(_ == "PUT /realms/eitheror"), 1)
    assertEquals(realms.calls.count(_ == "PUT /realms/casino-goldvibe"), 1)
    Protection.foreach((k, v) => assertEquals(settings(realms, "eitheror").path(k).asText(), v, k))
  }

  test("a realm whose every setting was loosened is given all ten") {
    val loosened = Map("bruteForceProtected" -> "false", "permanentLockout" -> "true", "failureFactor" -> "30", "waitIncrementSeconds" -> "1",
      "maxFailureWaitSeconds" -> "1", "maxDeltaTimeSeconds" -> "1", "minimumQuickLoginWaitSeconds" -> "1", "quickLoginCheckMilliSeconds" -> "1",
      "eventsEnabled" -> "false", "eventsExpiration" -> "60")
    val node = mapper.readTree(Realm.operators(root)).asInstanceOf[ObjectNode]
    loosened.foreach((k, v) => node.set(k, mapper.readTree(v)): Unit)
    val realms = InMemoryRealms()
    realms.importRealm(mapper.writeValueAsString(node))
    val made = ensure(realms).filter(_.startsWith("realm eitheror:"))
    assertEquals(made, Protection.map((k, v) => s"realm eitheror: $k set to $v"))
    assertEquals(realms.calls.count(_ == "PUT /realms/eitheror"), 1)
  }

  test("only the keys that differ are sent, and every other setting of the realm is kept") {
    val realms = InMemoryRealms()
    realms.importRealm(Realm.operators(root).replace("\"failureFactor\": 5", "\"failureFactor\": 10"))
    val made = ensure(realms).filter(_.startsWith("realm eitheror:"))
    assertEquals(made, Vector("realm eitheror: failureFactor set to 5"))
    assertEquals(realms.updates, Vector("eitheror" -> """{"failureFactor":5}"""))
    val s = settings(realms, "eitheror")
    assertEquals(s.path("displayName").asText(), mapper.readTree(Realm.operators(root)).path("displayName").asText())
    assert(s.path("roles").path("realm").size() > 0, "the roles are kept")
  }

  test("a second run reports nothing and sends no update") {
    val realms = InMemoryRealms()
    realms.importRealm(withoutProtection(Realm.operators(root)))
    ensure(realms)
    val before = realms.calls.size
    assertEquals(ensure(realms).filter(_.startsWith("realm ")), Vector.empty)
    assert(!realms.calls.drop(before).exists(_.startsWith("PUT /realms/")), realms.calls.drop(before).mkString("\n"))
  }

  test("a realm created in this run is not updated: it was imported from the file") {
    val realms = InMemoryRealms()
    val made = ensure(realms)
    assertEquals(made.filter(_.contains(" set to ")), Vector.empty)
    assert(!realms.calls.exists(_.startsWith("PUT /realms/")))
  }

  // ── the modules tool's own sign-in: casino-cli (spec 029 research R7) ──────

  private def cli(json: String): JsonNode =
    scala.jdk.CollectionConverters.IteratorHasAsScala(mapper.readTree(json).path("clients").elements()).asScala
      .find(_.path("clientId").asText() == "casino-cli").getOrElse(fail("no client casino-cli"))

  /** A public client admitting the device-code grant and no other, its tokens carrying the casino's audience and the realm's roles. */
  private def deviceOnly(c: JsonNode): Unit =
    assert(c.path("enabled").asBoolean(false), "enabled")
    assert(c.path("publicClient").asBoolean(false), "publicClient")
    for f <- Vector("standardFlowEnabled", "directAccessGrantsEnabled", "implicitFlowEnabled", "serviceAccountsEnabled") do
      assert(!c.path(f).asBoolean(true), f)
    assertEquals(c.path("attributes").path("oauth2.device.authorization.grant.enabled").asText(), "true")
    val scopes = scala.jdk.CollectionConverters.IteratorHasAsScala(c.path("defaultClientScopes").elements()).asScala.map(_.asText).toSet
    assert(Set("roles", "eitheror-casino-audience").subsetOf(scopes), scopes)

  /** The operators' realm as an installation imported it before spec 029: the file less `casino-cli`. */
  private def withoutCli(json: String): String =
    val node    = mapper.readTree(json).asInstanceOf[ObjectNode]
    val clients = node.withArray("clients")
    val at      = (0 until clients.size).find(i => clients.get(i).path("clientId").asText() == "casino-cli")
    at.foreach(clients.remove(_): Unit)
    mapper.writeValueAsString(node)

  test("the operators' realm file carries casino-cli: public, the device-code grant only") {
    deviceOnly(cli(Realm.operators(root)))
  }

  test("an operators' realm made before casino-cli is given it once, admitting the device-code grant only") {
    val realms = InMemoryRealms()
    realms.importRealm(withoutCli(Realm.operators(root)))
    assert(ensure(realms).contains("client casino-cli added to realm eitheror"))
    deviceOnly(mapper.readTree(realms.clients("eitheror" -> "casino-cli")))
    assert(!ensure(realms).exists(_.contains("casino-cli")), "a second run changes nothing")
  }

  test("a casino-cli admitting another grant is brought to the device-code grant only, naming each field") {
    val realms = InMemoryRealms()
    val node = mapper.readTree(Realm.operators(root)).asInstanceOf[ObjectNode]
    scala.jdk.CollectionConverters.IteratorHasAsScala(node.withArray("clients").elements()).asScala
      .collect { case c: ObjectNode if c.path("clientId").asText() == "casino-cli" => c }
      .foreach(_.put("directAccessGrantsEnabled", true).put("standardFlowEnabled", true): Unit)
    realms.importRealm(mapper.writeValueAsString(node))
    val made = ensure(realms).filter(_.contains("casino-cli"))
    assertEquals(made, Vector("client casino-cli in realm eitheror updated: standardFlowEnabled, directAccessGrantsEnabled"))
    deviceOnly(mapper.readTree(realms.clients("eitheror" -> "casino-cli")))
  }

  test("an operators' realm imported in this run already holds casino-cli: no client call") {
    val realms = InMemoryRealms()
    val made = ensure(realms)
    assert(!made.exists(_.contains("casino-cli")), made.mkString("\n"))
    assert(!realms.calls.contains("POST /realms/eitheror/clients"), realms.calls.mkString("\n"))
  }

  // ── features/brands/access.feature ────────────────────────────────────────

  private var realms   = InMemoryRealms()
  private var read     = Option.empty[JsonNode]
  private var failures = 0
  private var made     = Vector.empty[String]

  Given("the operators' realm of a new installation") { () =>
    realms = InMemoryRealms(); ensure(realms); read = Some(settings(realms, Realm.OperatorsRealm))
  }

  When("one operator's sign-in fails five times in a row") { () => failures = 5 }

  Then("further sign-ins for that operator are refused for a time") { () =>
    protectedAgainstGuessing(read.get, failures)
  }

  Then("the realm's record of sign-ins is kept for ninety days") { () => keepsSignInsNinetyDays(read.get) }

  Given("the player realm of a new brand") { () => realms = InMemoryRealms(); ensure(realms) }

  When("its settings are read") { () => read = Some(settings(realms, "casino-goldvibe")) }

  Then("its record of sign-ins is kept for ninety days") { () => keepsSignInsNinetyDays(read.get) }

  Given("an operators' realm made before these settings") { () =>
    realms = InMemoryRealms(); realms.importRealm(withoutProtection(Realm.operators(root)))
  }

  When("a brand is applied") { () => made = ensure(realms) }

  Then("the realm refuses further sign-ins after repeated failures and keeps its record of sign-ins for ninety days") { () =>
    assert(made.contains("realm eitheror: bruteForceProtected set to true"), made.mkString("\n"))
    val s = settings(realms, Realm.OperatorsRealm)
    protectedAgainstGuessing(s, 5)
    keepsSignInsNinetyDays(s)
  }

  Then("applying the brand again changes nothing in the realm") { () =>
    val before = realms.calls.size
    assertEquals(ensure(realms).filter(_.startsWith(s"realm ${Realm.OperatorsRealm}")), Vector.empty)
    assert(!realms.calls.drop(before).contains(s"PUT /realms/${Realm.OperatorsRealm}"))
  }

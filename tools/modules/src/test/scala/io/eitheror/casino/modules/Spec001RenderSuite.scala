package io.eitheror.casino.modules

import com.thinkmorestupidless.ankka.controlplane.api.ServiceSpec

/** Spec 001's rendering of a brand or shared manifest, which local mode keeps for the shared projects and spec 001's fixtures. */
class Spec001RenderSuite extends munit.FunSuite:

  private val brand = Fixtures.brand("goldvibe")
  // dev-kind as its control plane would report its retention: seven days (spec 029 FR-015, never its settings)
  private val plan  = Render.plan(brand, Some(Fixtures.devKind.withReport(Readiness.Facts(Map("topics.longestRetention" -> "7d"), Readiness.Reported))))

  private def env(service: String): Map[String, String] =
    plan.descriptors.find(_.name == service).get.service.env.flatMap(e => e.value.map(e.name -> _)).toMap

  test("one descriptor per service, at the image and runtime the manifest pins") {
    assertEquals(plan.descriptors.map(_.name), brand.services.map(_.name))
    plan.descriptors.foreach { d =>
      assertEquals(d.service.runtime, Some("0.18.0"))
      assert(d.service.image.endsWith(":0.1.0"))
      assertEquals(d.problems, Vector.empty, d.name)
    }
  }

  test("every service is embedded: none is a process") {
    assertEquals(plan.descriptors.find(_.name == "wallet").get.service.hosting, ServiceSpec.Embedded)
    assertEquals(Render.ProcessHosted, Set.empty[String])
    val shared = Render.plan(Fixtures.load("shared-payments"), None)
    // Scala since spec 005 R1: as a process it ran in the sidecar's 128Mi process allowance and was OOM-killed (T072).
    assertEquals(shared.descriptors.find(_.name == "psp-gateway").get.service.hosting, ServiceSpec.Embedded)
  }

  test("only kyc and reporting get a bucket") {
    assertEquals(plan.descriptors.filter(_.service.provisionObjectStorage).map(_.name).toSet, Set("kyc", "reporting"))
  }

  test("a brand service trusts its own players' realm and the operators' realm, and knows its brand") {
    val wallet = env("wallet")
    assertEquals(wallet("ANKKA_AUTH_ISSUERS"), "player,staff")
    assert(wallet("ANKKA_AUTH_PLAYER_ISSUER").endsWith("/realms/casino-goldvibe"))
    assert(wallet("ANKKA_AUTH_STAFF_ISSUER").endsWith("/realms/eitheror"))
    assertEquals(wallet("ANKKA_AUTH_PLAYER_AUDIENCE"), "casino-goldvibe")
    assertEquals(wallet("CASINO_BRAND"), "goldvibe")
    assertEquals(wallet("CASINO_REAL_MONEY"), "false")
  }

  test("a service reads its issuers' keys from inside the cluster when the installation names where; the issuer stays public") {
    val pin = brand.services.head
    def envWith(i: Option[Installation]) = Render.descriptor(brand, pin, i).service.env.flatMap(e => e.value.map(e.name -> _)).toMap
    val inside = Fixtures.devKind.copy(settings = Fixtures.devKind.settings + ("KEYCLOAK_JWKS_BASE" -> "http://casino-keycloak.casino-identity.svc"))
    val keys   = envWith(Some(inside))
    assertEquals(keys("ANKKA_AUTH_STAFF_JWKS_URL"), "http://casino-keycloak.casino-identity.svc/realms/eitheror/protocol/openid-connect/certs")
    assertEquals(keys("ANKKA_AUTH_PLAYER_JWKS_URL"), "http://casino-keycloak.casino-identity.svc/realms/casino-goldvibe/protocol/openid-connect/certs")
    assertEquals(keys("ANKKA_AUTH_STAFF_ISSUER"), s"${brand.issuerBase.stripSuffix("/")}/realms/eitheror")
    val public = envWith(Some(Fixtures.devKind.copy(settings = Fixtures.devKind.settings - "KEYCLOAK_JWKS_BASE")))
    assertEquals(public("ANKKA_AUTH_STAFF_JWKS_URL"), s"${brand.issuerBase.stripSuffix("/")}/realms/eitheror/protocol/openid-connect/certs")
  }

  test("a shared service trusts the operators' realm only") {
    val shared = Render.plan(Fixtures.load("shared-payments"), None)
    val env = shared.descriptors.head.service.env.flatMap(e => e.value.map(e.name -> _)).toMap
    assertEquals(env("ANKKA_AUTH_ISSUERS"), "staff")
    assert(!env.contains("CASINO_BRAND"))
  }

  test("the shared payments' ingest renders its settings and trusts the operators' realm, as merchant and psp-gateway do (spec 006 R13)") {
    val shared = Render.plan(Manifest.load(Fixtures.root.resolve("shared/payments/manifest.json")).fold(ps => throw AssertionError(ps.mkString("; ")), identity), None)
    def env(name: String) = shared.descriptors.find(_.name == name).get.service.env.flatMap(e => e.value.map(e.name -> _)).toMap
    val ingest = env("ingest")
    assertEquals(Seq("MERCHANT_SERVICE", "ANSWER_BOUND", "RATE_LIMIT", "BODY_BOUND", "REQUEST_ID_BOUND", "REQUEST_ID_RETENTION", "RECORD_RETENTION").map(ingest.get),
      Seq("merchant", "10s", "600", "65536", "128", "24h", "90d").map(Some(_)))
    val auth = ingest.filter(_._1.startsWith("ANKKA_AUTH_"))
    assertEquals(auth("ANKKA_AUTH_ISSUERS"), "staff")
    assertEquals(auth, env("merchant").filter(_._1.startsWith("ANKKA_AUTH_")))
    assertEquals(auth, env("psp-gateway").filter(_._1.startsWith("ANKKA_AUTH_")))
  }

  test("a secret reference renders as a secretKeyRef, never a value") {
    // goldvibe's manifest names no project secret since game-provider keeps its provider
    // configuration in its own secret store (spec 003 research R4), so the test names one.
    val withSecret = brand.copy(
      services = brand.services.map(s => if s.name == "engagement" then s.copy(env = s.env + ("SENDER_KEY" -> "secret:engagement-mail/KEY")) else s),
      secrets = brand.secrets :+ SecretRef("engagement-mail", Vector("KEY"))
    )
    val ref = Render.plan(withSecret, Some(Fixtures.devKind)).descriptors.find(_.name == "engagement").get.service.env.find(_.name == "SENDER_KEY").get
    assertEquals(ref.value, None)
    assertEquals(ref.secretKeyRef.map(r => r.name -> r.key), Some("engagement-mail" -> "KEY"))
  }

  test("a setting reference renders the installation's value, and is left out where the installation has none (spec 005 T069)") {
    val shared  = Fixtures.load("shared-payments")
    def env(i: Option[Installation]) =
      Render.plan(shared, i).descriptors.find(_.name == "psp-gateway").get.service.env.flatMap(e => e.value.map(e.name -> _)).toMap
    val devKind = env(Some(Fixtures.devKind))
    assertEquals(devKind.get("DREAMZPAY_BASE_URL"), Some("http://psp-stub.casino-stubs.svc:18103"))
    assertEquals(devKind.get("PUBLIC_URL"), Some("https://psp-gateway-payments.127.0.0.1.sslip.io:8443"))
    assertEquals(devKind.get("PROVIDER_TIMEOUT"), Some("20s"), "a literal is still a literal")
    val bare = env(Some(Fixtures.devKind.copy(settings = Fixtures.devKind.settings - "DREAMZPAY_BASE_URL" + ("T365_BASE_URL" -> ""))))
    assert(!bare.contains("DREAMZPAY_BASE_URL"), "a missing setting leaves the variable out")
    assert(!bare.contains("T365_BASE_URL"), "an empty setting leaves the variable out")
    assert(!bare.values.exists(_.startsWith("setting:")), "no reference reaches a descriptor")
    assert(!env(None).contains("PUBLIC_URL"), "without an installation nothing is resolved")
    val uses = Render.settingUses(shared, Some(Fixtures.devKind))
    assertEquals(uses.count(_.service == "psp-gateway"), 13)
    // spec 034 FR-013: Gigadat's source addresses are empty on dev-kind, which turns the check off
    val set = uses.filterNot(_.setting == "GIGADAT_WEBHOOK_SOURCE_IPS")
    assert(set.forall(_.value.isDefined), set.filter(_.value.isEmpty).map(_.setting).mkString(", "))
  }

  test("ten topic declarations with their partitions; the status is told what ankka 0.11 cannot declare") {
    assertEquals(plan.topics.map(_.declaration.name).toSet.size, 10)
    plan.topics.foreach(t => assert(t.notes.exists(_.contains("lacks 043")), t.declaration.name))
  }

  test("a fact topic on an installation keeping facts for days is noted as below its intent") {
    val facts = plan.topics.find(_.declaration.name == "money.transactions").get
    assert(facts.notes.exists(_.startsWith("retention below intent")), facts.notes.mkString("; "))
    val push = plan.topics.find(_.declaration.name == "casino.push").get
    assert(!push.notes.exists(_.startsWith("retention below intent")), push.notes.mkString("; "))
  }

  test("a shared project's grants are made once per brand, and its grant to another shared project once (spec 018)") {
    val shared = Render.plan(Fixtures.load("shared-payments"), None, Vector("goldvibe", "spinvibe"))
    assertEquals(shared.grantsMade.map(_.principal).toSet,
      Set("service:goldvibe/payouts", "service:goldvibe/players", "service:spinvibe/payouts", "service:spinvibe/players", "service:reasoner/audit"))
    assertEquals(shared.grantsMade.count(_.principal == "service:reasoner/audit"), 1)
    assertEquals(shared.grantsMade.filter(_.principal == "service:goldvibe/payouts").map(_.target),
      Vector("route:psp-gateway POST /v1/payments/withdrawals", "route:psp-gateway GET /v1/payments/withdrawals/{requestId}",
        "route:psp-gateway GET /v1/payments/withdrawal-terminals"))
  }

  test("a brand's rendered plan receives the gateway's three payout grants (spec 005 research R12)") {
    assertEquals(plan.grantsReceived.filter(_.target.startsWith("route:psp-gateway")).map(_.target),
      Vector("route:psp-gateway POST /v1/payments/withdrawals", "route:psp-gateway GET /v1/payments/withdrawals/{requestId}",
        "route:psp-gateway GET /v1/payments/withdrawal-terminals"))
  }

  test("shared payments' merchant is told every brand to seed, from the repository's brand manifests (spec 004 FR-003)") {
    val shared   = Render.plan(Fixtures.load("shared-payments"), None, Vector("spinvibe", "goldvibe"))
    val merchant = shared.descriptors.find(_.name == "merchant").get
    assertEquals(merchant.service.env.find(_.name == "MERCHANT_BRANDS").flatMap(_.value), Some("""[{"slug":"goldvibe"},{"slug":"spinvibe"}]"""))
    assert(!shared.descriptors.find(_.name == "ingest").get.service.env.exists(_.name == "MERCHANT_BRANDS"))
  }


  test("spec 013: the programme's service is told every brand whose facts it consumes, comma-separated") {
    val shared    = Render.plan(Manifest.load(Fixtures.root.resolve("shared/programme/manifest.json")).fold(ps => throw AssertionError(ps.mkString("; ")), identity),
      None, Vector("spinvibe", "goldvibe"))
    val programme = shared.descriptors.find(_.name == "affiliate-programme").get
    assertEquals(programme.service.env.find(_.name == "PROGRAMME_BRANDS").flatMap(_.value), Some("goldvibe,spinvibe"))
    assertEquals(programme.service.env.find(_.name == "KEYCLOAK_ADMIN_PASSWORD").flatMap(_.secretKeyRef).map(_.name), Some("keycloak-operators-admin"))
  }

  test("spec 018: the shared audit is told every brand whose records and module changes it consumes, comma-separated") {
    val shared = Render.plan(Manifest.load(Fixtures.root.resolve("shared/reasoner/manifest.json")).fold(ps => throw AssertionError(ps.mkString("; ")), identity),
      None, Vector("spinvibe", "goldvibe"))
    val audit = shared.descriptors.find(_.name == "audit").get
    assertEquals(audit.service.env.find(_.name == "AUDIT_BRANDS").flatMap(_.value), Some("goldvibe,spinvibe"))
    assertEquals(audit.service.env.find(_.name == "KEYCLOAK_ADMIN_PASSWORD").flatMap(_.secretKeyRef).map(_.name), Some("keycloak-operators-admin"))
  }

  // ── the shared manifests read the installation's settings (spec 029 FR-014, research R13; T020) ────────────

  private val R13 = Map(
    "payments"  -> Map("merchant" -> Map("KEYCLOAK_URL" -> "KEYCLOAK_ISSUER_BASE", "OPERATOR_CONSOLE_URL" -> "PAYMENTS_OPERATOR_CONSOLE_URL")),
    "reasoner"  -> Map("audit" -> Map("KEYCLOAK_URL" -> "KEYCLOAK_ISSUER_BASE")),
    "programme" -> Map("affiliate-programme" -> Map("KEYCLOAK_URL" -> "KEYCLOAK_ISSUER_BASE", "AFFILIATE_PORTAL_BASE_URL" -> "AFFILIATE_PORTAL_BASE_URL",
      "AFFILIATE_BACKOFFICE_BASE_URL" -> "AFFILIATE_BACKOFFICE_BASE_URL", "PUBLIC_URL" -> "PROGRAMME_PUBLIC_URL")),
    "tools"     -> Map("game-provider-simulator" -> Map("SIMULATOR_BRANDS" -> "SIMULATOR_BRANDS", "SIMULATOR_EXTERNAL_URL" -> "SIMULATOR_EXTERNAL_URL")),
    "games"     -> Map.empty[String, Map[String, String]]
  )

  private def sharedManifest(project: String): SharedManifest =
    Manifest.load(Fixtures.root.resolve(s"shared/$project/manifest.json")).fold(ps => throw AssertionError(ps.mkString("; ")), identity).asInstanceOf[SharedManifest]

  for (project, services) <- R13 do
    test(s"shared $project names no installation's address: its issuer and R13's values are settings (spec 029 R13)") {
      val m = sharedManifest(project)
      assertEquals(m.issuerBase, "setting:KEYCLOAK_ISSUER_BASE")
      services.foreach((service, vars) => vars.foreach { (variable, setting) =>
        assertEquals(m.services.find(_.name == service).get.env.get(variable), Some(s"setting:$setting"), s"$service.$variable")
      })
      val text = java.nio.file.Files.readString(Fixtures.root.resolve(s"shared/$project/manifest.json"))
      assert(!text.contains("127.0.0.1.sslip.io"), s"shared/$project/manifest.json names the local installation")
    }

  test("a shared project's issuer is the installation's KEYCLOAK_ISSUER_BASE, and dev-kind's renders as before (spec 029 FR-014)") {
    def staff(i: Option[Installation]) =
      Render.plan(sharedManifest("payments"), i).descriptors.find(_.name == "merchant").get.service.env.flatMap(e => e.value.map(e.name -> _)).toMap
    val devKind = staff(Some(Fixtures.devKind))
    assertEquals(devKind.get("ANKKA_AUTH_STAFF_ISSUER"), Some("https://auth-casino.127.0.0.1.sslip.io:8443/realms/eitheror"))
    assertEquals(devKind.get("KEYCLOAK_URL"), Some("https://auth-casino.127.0.0.1.sslip.io:8443"))
    assertEquals(devKind.get("OPERATOR_CONSOLE_URL"), Some("https://payments.127.0.0.1.sslip.io:8443"))
    val elsewhere = staff(Some(Fixtures.devKind.copy(settings = Fixtures.devKind.settings + ("KEYCLOAK_ISSUER_BASE" -> "https://auth.example.test"))))
    assertEquals(elsewhere.get("ANKKA_AUTH_STAFF_ISSUER"), Some("https://auth.example.test/realms/eitheror"))
    assertEquals(elsewhere.get("KEYCLOAK_URL"), Some("https://auth.example.test"))
    assert(!staff(None).contains("ANKKA_AUTH_STAFF_ISSUER"), "without an installation the issuer is not resolved")
    assert(!staff(None).values.exists(_.startsWith("setting:")), "no reference reaches a descriptor")
  }

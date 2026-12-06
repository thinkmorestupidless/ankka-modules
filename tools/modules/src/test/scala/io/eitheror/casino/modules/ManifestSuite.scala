package io.eitheror.casino.modules

class ManifestSuite extends munit.FunSuite:

  private def refused(name: String): Vector[Problem] =
    Manifest.load(Fixtures.manifest(name)) match
      case Left(problems) => problems
      case Right(_)       => fail(s"$name was accepted")

  test("the pilot's manifest is valid") {
    val brand = Fixtures.brand("goldvibe")
    assertEquals(brand.slug, "goldvibe")
    assertEquals(brand.services.size, 11)
    assert(!brand.services.exists(_.name == "public-api"), "the pilot excludes public-api (FR-007)")
    assertEquals(brand.topics.size, 10)
  }

  test("a reserved slug is refused naming it") {
    val problems = refused("bad-slug")
    assert(problems.exists(p => p.message.contains("payments")), problems.mkString("\n"))
  }

  test("a topic the contract does not list is refused naming it") {
    val problems = refused("unknown-topic")
    assert(problems.exists(_.message.contains("casino.jackpots")), problems.mkString("\n"))
  }

  test("a part the contract does not list is refused naming it") {
    val problems = refused("unknown-service")
    assert(problems.exists(_.message.contains("jackpots")), problems.mkString("\n"))
  }

  test("an image tagged latest is refused") {
    assert(refused("latest-tag").exists(_.message.contains("latest")))
  }

  test("merchant may be exposed: it serves the payments backoffice from a browser (spec 004 research R1)") {
    Manifest.load(Fixtures.manifest("expose-service-only")) match
      case Left(problems) => fail(problems.mkString("\n"))
      case Right(m)       => assert(m.services.exists(p => p.name == "merchant" && p.expose))
  }

  test("a brand missing a service of FR-002 is refused") {
    assert(refused("missing-service").exists(p => p.rule == "services" && p.message.contains("wallet")))
  }

  test("a grant FR-016 does not allow is refused") {
    assert(refused("extra-grant").exists(p => p.rule == "grants-made" && p.message.contains("spinvibe")))
  }

  test("a shared project is checked against FR-003") {
    assert(Manifest.load(Fixtures.manifest("shared-payments")).isRight)
    assert(refused("shared-missing-service").exists(_.message.contains("ingest")))
  }

  test("the repository's payments manifest reads the gateway's addresses from the installation (spec 005 T069)") {
    val path     = Fixtures.root.resolve("shared/payments/manifest.json")
    val manifest = Manifest.load(path).fold(ps => throw AssertionError(ps.mkString("; ")), identity)
    val gateway  = manifest.services.find(_.name == "psp-gateway").get
    val urls = Vector("DREAMZPAY_BASE_URL", "UNITYFINANCE_PAY_URL", "UNITYFINANCE_API_URL", "T365_BASE_URL", "COZENI_BASE_URL",
      "EUPAYMENTZ_BASE_URL", "GIGADAT_BASE_URL", "BOUNCEMONEY_BASE_URL", "MORPHOSIS_BASE_URL", "DIGITARIUM_SANDBOX_URL",
      "DIGITARIUM_PRODUCTION_URL")
    urls.foreach(u => assertEquals(gateway.env.get(u), Some(s"setting:$u"), u))
    assertEquals(gateway.env.get("PUBLIC_URL"), Some("setting:PSP_GATEWAY_PUBLIC_URL"))
    assert(gateway.env.contains("PROVIDER_TIMEOUT") && gateway.env.contains("REDRIVE_INTERVAL"))
    // dev-kind names every one at psp-stub; a production installation's settings name none until an operator
    // sets each from its contract, so the gateway refuses by name
    // spec 034 FR-013: Gigadat's source addresses are empty on dev-kind, which turns the check off
    val devKind = Render.settingUses(manifest, Some(Fixtures.devKind)).filter(u => u.service == "psp-gateway" && u.setting != "GIGADAT_WEBHOOK_SOURCE_IPS")
    assert(devKind.forall(_.value.isDefined), devKind.filter(_.value.isEmpty).map(_.setting).mkString(", "))
    val production = Installation("production", urls.map(_ -> "").toMap + ("PSP_GATEWAY_PUBLIC_URL" -> "https://psp-gateway-payments.example.test"),
      java.nio.file.Path.of("casino/settings.env"))
    val onProduction = Render.settingUses(manifest, Some(production)).filter(u => urls.contains(u.setting))
    assertEquals(onProduction.size, 11)
    assert(onProduction.forall(_.value.isEmpty), onProduction.filter(_.value.isDefined).map(_.setting).mkString(", "))
    assert(Render.settingUses(manifest, Some(production)).exists(u => u.setting == "PSP_GATEWAY_PUBLIC_URL" && u.value.isDefined))
  }

  test("the tools project holds the game provider simulator and nothing else (spec 020)") {
    val path = Fixtures.root.resolve("shared/tools/manifest.json")
    assert(Manifest.load(path).isRight, Manifest.load(path).left.toOption.mkString)
    val text = java.nio.file.Files.readString(path).replace("\"game-provider-simulator\"", "\"audit\"")
    assert(Manifest.parse(text).isLeft, "a service of another project is refused in tools")
  }

  test("tools is a reserved slug: no brand may take it") {
    val text = java.nio.file.Files.readString(Fixtures.manifest("goldvibe")).replace("\"goldvibe\"", "\"tools\"")
    Manifest.parse(text) match
      case Left(problems) => assert(problems.exists(_.message.contains("tools")), problems.mkString("\n"))
      case Right(_)       => fail("a brand named tools was accepted")
  }

  test("the simulator's project is refused on an installation that takes real money") {
    val out = Output.Collected()
    val code = Main.run(Main.parse(Seq("validate", "shared/tools/manifest.json", "--installation", "dev-kind", "--real-money")), Fixtures.root, out, () => fail("no control plane is needed"))
    assertEquals(code, 1)
    assert(out.lines.exists(_.contains("never runs on an installation that takes real money")), out.lines.mkString("\n"))
  }

  test("the games project holds the house provider and nothing else (spec 026)") {
    val path = Fixtures.root.resolve("shared/games/manifest.json")
    assert(Manifest.load(path).isRight, Manifest.load(path).left.toOption.mkString)
    val text = java.nio.file.Files.readString(path).replace("\"provider\"", "\"game-provider-simulator\"")
    assert(Manifest.parse(text).isLeft, "the simulator is refused in games")
  }

  test("the house provider's project is not refused on an installation that takes real money, where tools is") {
    def validate(manifest: String) =
      val out  = Output.Collected()
      val code = Main.run(Main.parse(Seq("validate", manifest, "--installation", "dev-kind", "--real-money")), Fixtures.root, out, () => fail("no control plane is needed"))
      (code, out.lines)
    // dev-kind itself does not meet a real-money installation's facts; what is asserted is the
    // refusal of the project, which tools has and games must not.
    val refusal = "never runs on an installation that takes real money"
    val (_, games) = validate("shared/games/manifest.json")
    assert(!games.exists(_.contains(refusal)), games.mkString("\n"))
    assert(!games.exists(_.contains("project 'games'")), games.mkString("\n"))
    assert(validate("shared/tools/manifest.json")._2.exists(_.contains(refusal)))
  }

  test("a slug longer than 42 characters is refused, so every service's address is one DNS label") {
    val long = "g" * 43
    val text = java.nio.file.Files.readString(Fixtures.manifest("goldvibe")).replace("\"goldvibe\"", s"\"$long\"")
    assert(Manifest.parse(text).isLeft)
  }

  test("validating makes no call") {
    val out = Output.Collected()
    val code = Main.run(Main.parse(Seq("validate", "tests/fixtures/manifests/unknown-topic.json")), Fixtures.root, out, () => fail("no control plane is needed"))
    assertEquals(code, 1)
    assert(out.lines.contains("calls: 0"))
  }

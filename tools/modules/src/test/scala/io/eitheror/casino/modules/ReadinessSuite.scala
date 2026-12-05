package io.eitheror.casino.modules

import Readiness.Verdict

class ReadinessSuite extends munit.FunSuite:

  private def fixture(name: String): Installation =
    Installation.fromFile(name, Fixtures.root.resolve(s"tests/fixtures/installations/$name/settings.env"))
      .fold(e => throw AssertionError(e), identity)

  private def failing(name: String): Vector[String] =
    Readiness.conditions(fixture(name)).filterNot(_.verdict == Verdict.Met).map(_.name)

  test("an installation meeting every condition is fit") {
    assert(Readiness.fit(Readiness.conditions(fixture("fit"))))
  }

  test("the gke overlay as written is fit") {
    assert(Readiness.fit(Readiness.conditions(Installation.load(Fixtures.root, "gke").toOption.get)))
  }

  test("dev-kind fails every condition") {
    val conditions = Readiness.conditions(Fixtures.devKind)
    // spec 034: Gigadat at the stub with no source addresses, and marked for tests
    assertEquals(conditions.count(_.verdict == Verdict.Failed), 6)
  }

  for (name, condition) <- Vector(
      "no-offcluster-copy" -> "the backups",
      "erasure-off"        -> "the erasure of personal data",
      "one-keyring"        -> "the erasure of personal data",
      "retention-default"  -> "the retention of facts",
      "one-copy"           -> "the copies of its facts",
      "two-brokers"        -> "the copies of its facts",
      // spec 034 FR-013, FR-012: two conditions read from the installation's own settings
      "gigadat-no-sources" -> "the payment provider's source addresses",
      "gigadat-malformed"  -> "the payment provider's source addresses",
      "marked-for-tests"   -> "the test address"
    )
  do
    test(s"$name fails $condition and nothing else") {
      assertEquals(failing(name), Vector(condition))
    }

  test("a condition that cannot be read refuses as one that fails") {
    val conditions = Readiness.conditions(fixture("unknown-backup"))
    assertEquals(conditions.find(_.name == "the backups").map(_.verdict), Some(Verdict.Unknown))
    assert(!Readiness.fit(conditions))
    assert(Readiness.refusals(conditions).head.message.contains("unknown"))
  }

  test("each refusal names the condition and where it was read") {
    val refusals = Readiness.refusals(Readiness.conditions(fixture("one-copy")))
    assertEquals(refusals.size, 1)
    assert(refusals.head.message.contains("FR-038 the copies of its facts"))
    assert(refusals.head.message.contains("settings.env"))
  }

  test("a real-money manifest on an unfit installation is refused before any call") {
    val out = Output.Collected()
    val code = Main.run(Main.parse(Seq("apply", "tests/fixtures/manifests/real-money.json", "--installation", "dev-kind")),
      Fixtures.root, out, () => fail("no call may be made"))
    assertEquals(code, 1)
    assert(out.lines.exists(_.contains("FR-035 the backups")))
    assert(out.lines.contains("calls: 0"))
  }

  // ── spec 034: conditions the tool reads from the installation's settings ───

  test("Gigadat enabled with its source addresses is fit, IPv4, IPv6 and bare addresses alike") {
    assert(Readiness.fit(Readiness.conditions(fixture("gigadat-sources"))), Readiness.conditions(fixture("gigadat-sources")).map(_.line).mkString("\n"))
  }

  test("an installation that does not enable Gigadat needs no source addresses") {
    val c = Readiness.conditions(fixture("fit")).find(_.name == "the payment provider's source addresses")
    assertEquals(c.map(_.verdict), Some(Verdict.Met))
  }

  test("a malformed source address list is named as malformed, with the entry that does not parse") {
    val c = Readiness.conditions(fixture("gigadat-malformed")).find(_.name == "the payment provider's source addresses").get
    assertEquals(c.verdict, Verdict.Failed)
    assert(c.detail.contains("not-an-address"), c.detail)
  }

  test("the source address grammar is the original's: CIDRs or bare addresses, blanks skipped, any bad entry refused") {
    assertEquals(Readiness.sourceAddresses(" 203.0.113.0/24 , ,198.51.100.7, 2001:db8::/32, ::1"), Right(4))
    assertEquals(Readiness.sourceAddresses(" , "), Right(0))
    // the gateway's Cidr refuses the last two at start, so the tool does too (spec 034 review)
    for bad <- Vector("203.0.113.0/33", "2001:db8::/129", "300.1.1.1", "203.0.113", "example.com", "10.0.0.0/x", "1.2.3.4/",
        "010.0.0.1", "::ffff:203.0.113.0/120") do
      assert(Readiness.sourceAddresses(bad).isLeft, bad)
  }

  test("a real-money brand is refused on an installation marked for tests, naming the setting") {
    val values = Values.load(Fixtures.root.resolve("tools/modules/src/test/resources/values/goldvibe-real-money.json"), Main.valuesView(Fixtures.root)).toOption.get
    val inst   = fixture("marked-for-tests")
    val refusals = BrandCommands.realMoney(values, "goldvibe", Some(inst), Some(Readiness.fromOverlay(inst)))
    assertEquals(refusals.size, 1, refusals.mkString("\n"))
    assert(refusals.head.contains("the test address") && refusals.head.contains("TRUST_TEST_ADDRESS"), refusals.head)
  }

  test("a real-money brand is refused on an installation enabling Gigadat with no source addresses, naming the setting") {
    val values = Values.load(Fixtures.root.resolve("tools/modules/src/test/resources/values/goldvibe-real-money.json"), Main.valuesView(Fixtures.root)).toOption.get
    val inst   = fixture("gigadat-no-sources")
    val refusals = BrandCommands.realMoney(values, "goldvibe", Some(inst), Some(Readiness.fromOverlay(inst)))
    assertEquals(refusals.size, 1, refusals.mkString("\n"))
    assert(refusals.head.contains("the payment provider's source addresses") && refusals.head.contains("GIGADAT_WEBHOOK_SOURCE_IPS"), refusals.head)
  }

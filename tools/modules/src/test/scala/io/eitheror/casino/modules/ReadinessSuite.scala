package io.eitheror.casino.modules

import Readiness.Verdict

/**
 * Whether an installation is fit for real money (spec 001 FR-035 to FR-038, FR-040; spec 029 FR-015): the
 * platform's facts only from `GET /installation`, in ankka 0.18.0's shape (spec 029 research, T003), the
 * casino's conditions from the settings. Each fixture under `tests/fixtures/installations/` is the settings
 * and, beside them, what the installation reports (`installation.json`).
 */
class ReadinessSuite extends munit.FunSuite:

  private def settings(name: String): Installation = Fixtures.fixtureSettings(name)
  private def reported(name: String): Readiness.Facts = Readiness.fromControlPlane(Fixtures.fixtureReport(name))

  private def conditions(name: String): Vector[Readiness.Condition] = Readiness.conditions(reported(name), Some(settings(name)))

  private def failing(name: String): Vector[String] = conditions(name).filterNot(_.verdict == Verdict.Met).map(_.name)

  /** `GET /installation` at ankka 0.18.0, as research T003 read it: every fact readiness reads. */
  private val AtEighteen =
    """{"platformVersion":"0.18.0",
      | "backups":{"backupTarget":"object-store","retentionDays":30,"copyRequired":true,"sharesFailureDomain":false,"encryption":"x"},
      | "broker":{"nodes":3,"defaultCopies":3,"minInSync":2},
      | "retention":{"unbounded":true},
      | "erasure":{"enabled":true,"keyringInstances":2}}""".stripMargin

  test("GET /installation at ankka 0.18.0 is read as the vendor's facts, naming the control plane") {
    val facts = Readiness.fromControlPlane(AtEighteen)
    assertEquals(facts.source, "GET /installation")
    assertEquals(facts.values, Map(
      "backups.target" -> "object-store", "backups.copyRequired" -> "true", "backups.sharesFailureDomain" -> "false",
      "erasure.enabled" -> "true", "erasure.keyringInstances" -> "2",
      "broker.nodes" -> "3", "broker.defaultCopies" -> "3", "broker.minInSync" -> "2",
      "topics.longestRetention" -> "unbounded"))
    assert(Readiness.fit(Readiness.conditions(facts, None)))
  }

  test("retention is read from 057's retention: unbounded, or the longest it keeps, the field not used absent") {
    def retention(json: String) = Readiness.fromControlPlane(s"""{"retention":$json}""").get("topics.longestRetention")
    assertEquals(retention("""{"unbounded":true}"""), Some("unbounded"))
    assertEquals(retention("""{"longest":"30d"}"""), Some("30d"))
    assertEquals(retention("""{"longest":"30d","unbounded":false}"""), Some("30d"))
    assertEquals(retention("""{"unbounded":false,"longest":null}"""), None)
    assertEquals(retention("""{}"""), None)
    // the old name is not read: a fact is read from where ankka reports it
    assertEquals(Readiness.fromControlPlane("""{"topics":{"longestRetention":"unbounded"}}""").get("topics.longestRetention"), None)
  }

  test("a retention the installation reports as bounded fails the retention of facts, naming what it reports") {
    val facts = Readiness.fromControlPlane(AtEighteen.replace(""""retention":{"unbounded":true}""", """"retention":{"longest":"30d"}"""))
    val c = Readiness.conditions(facts, None).find(_.name == "the retention of facts").get
    assertEquals(c.verdict, Verdict.Failed)
    assert(c.detail.contains("topics.longestRetention 30d, wanted unbounded"), c.detail)
  }

  test("a fact the installation does not report is unmet, naming the control plane") {
    val facts = Readiness.fromControlPlane(AtEighteen.replace(""""erasure":{"enabled":true,"keyringInstances":2}""", """"unrelated":{}"""))
    val unmet = Readiness.check(Readiness.core.requires, Map("casino-real-money" -> "true"), facts)
    assertEquals(unmet.map(_.fact), Vector("erasure.enabled", "erasure.keyringInstances"))
    assert(unmet.forall(_.toString.endsWith("not reported (from GET /installation)")), unmet.mkString("\n"))
  }

  test("a control plane that cannot be reached reports nothing, and every fact is unmet naming it") {
    val facts = Readiness.reportedBy(throw ControlPlaneError(503, "down"))
    assertEquals(facts.values, Map.empty)
    assert(facts.source.startsWith("GET /installation"), facts.source)
    assert(facts.source.contains("down"), facts.source)
    assertEquals(Readiness.conditions(facts, None).map(_.verdict).distinct, Vector(Verdict.Unknown))
  }

  test("an installation meeting every condition is fit") {
    assert(Readiness.fit(conditions("fit")), conditions("fit").map(_.line).mkString("\n"))
  }

  test("dev-kind fails the casino's conditions from its settings, and with nothing reported the platform's are unknown") {
    val cs = Readiness.conditions(Readiness.Facts(Map.empty, "GET /installation"), Some(Fixtures.devKind))
    // spec 034: Gigadat at the stub with no source addresses, and marked for tests
    assertEquals(cs.filter(_.verdict == Verdict.Failed).map(_.name), Vector("the payment provider's source addresses", "the test installation"))
    assertEquals(cs.count(_.verdict == Verdict.Unknown), 4)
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
      "marked-for-tests"   -> "the test installation"
    )
  do
    test(s"$name fails $condition and nothing else") {
      assertEquals(failing(name), Vector(condition))
    }

  test("a condition that cannot be read refuses as one that fails") {
    val cs = conditions("unknown-backup")
    assertEquals(cs.find(_.name == "the backups").map(_.verdict), Some(Verdict.Unknown))
    assert(!Readiness.fit(cs))
    assert(Readiness.refusals(cs).head.message.contains("unknown"))
  }

  test("each refusal names the condition and where it was read: a reported fact the control plane, a setting the settings") {
    val reportedRefusals = Readiness.refusals(conditions("one-copy"))
    assertEquals(reportedRefusals.size, 1)
    assert(reportedRefusals.head.message.contains("FR-038 the copies of its facts"))
    assert(reportedRefusals.head.message.contains("from GET /installation"), reportedRefusals.head.message)
    val settingRefusals = Readiness.refusals(conditions("gigadat-no-sources"))
    assert(settingRefusals.head.message.contains("settings.env"), settingRefusals.head.message)
  }

  test("the mapping of settings to the platform's facts is gone") {
    assert(!Readiness.getClass.getMethods.exists(_.getName == "fromOverlay"))
  }

  // ── spec 034: conditions the tool reads from the installation's settings ───

  test("Gigadat enabled with its source addresses is fit, IPv4, IPv6 and bare addresses alike") {
    assert(Readiness.fit(conditions("gigadat-sources")), conditions("gigadat-sources").map(_.line).mkString("\n"))
  }

  test("an installation that does not enable Gigadat needs no source addresses") {
    val c = conditions("fit").find(_.name == "the payment provider's source addresses")
    assertEquals(c.map(_.verdict), Some(Verdict.Met))
  }

  test("a malformed source address list is named as malformed, with the entry that does not parse") {
    val c = conditions("gigadat-malformed").find(_.name == "the payment provider's source addresses").get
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

  private def realMoneyValues =
    Values.load(Fixtures.root.resolve("tools/modules/src/test/resources/values/goldvibe-real-money.json"), Main.valuesView(Fixtures.root)).toOption.get

  test("a real-money brand on an installation marked for tests is refused naming TEST_INSTALLATION, before any fact is read") {
    val inst = settings("marked-for-tests")
    val refusals = BrandCommands.realMoney(realMoneyValues, "goldvibe", Some(inst), fail("no fact may be read on an installation marked for tests"))
    assertEquals(refusals, Vector(s"real-money: FR-040 the test installation: TEST_INSTALLATION=true (from ${inst.source})"))
  }

  test("a real-money brand is refused on an installation enabling Gigadat with no source addresses, naming the setting") {
    val inst = settings("gigadat-no-sources")
    val refusals = BrandCommands.realMoney(realMoneyValues, "goldvibe", Some(inst), Some(reported("gigadat-no-sources")))
    assertEquals(refusals.size, 1, refusals.mkString("\n"))
    assert(refusals.head.contains("the payment provider's source addresses") && refusals.head.contains("GIGADAT_WEBHOOK_SOURCE_IPS"), refusals.head)
  }

  test("a real-money manifest on an installation marked for tests is refused before any call") {
    val out = Output.Collected()
    val code = Main.run(Main.parse(Seq("apply", "tests/fixtures/manifests/real-money.json", "--installation", "dev-kind")),
      Fixtures.root, out, () => fail("no call may be made"))
    assertEquals(code, 1)
    assert(out.lines.exists(_.contains("FR-040 the test installation: TEST_INSTALLATION=true")), out.lines.mkString("\n"))
    assert(out.lines.contains("calls: 0"))
  }

  test("a real-money manifest on an installation that is not marked is checked against what the control plane reports") {
    val out = Output.Collected()
    val cp = InMemoryControlPlane(installationJson = Some(Fixtures.fixtureReport("one-copy")))
    val code = Main.run(Main.parse(Seq("validate", "tests/fixtures/manifests/real-money.json", "--installation", "../../tests/fixtures/installations/fit")),
      Fixtures.root, out, () => cp)
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.exists(l => l.contains("FR-038 the copies of its facts") && l.contains("GET /installation")), out.lines.mkString("\n"))
  }

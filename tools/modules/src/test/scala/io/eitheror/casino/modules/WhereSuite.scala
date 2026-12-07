package io.eitheror.casino.modules

import java.nio.file.{Files, Path}

/** Research R1: where an installation's settings, a tenant's values and its lock are read from (spec 029 FR-005). */
class WhereSuite extends munit.FunSuite:

  private val root = Fixtures.root

  private def args(flags: (String, String)*): Main.Args = Main.Args(Vector("render", "goldvibe"), flags.toMap, Set.empty)

  private def from(a: Main.Args, env: Map[String, String] = Map.empty): Either[String, Where] = Where.from(a, env, root)

  private lazy val dir: Path = Fixtures.installationDir()

  test("--installation-dir names the installation's directory") {
    assertEquals(from(args("--installation-dir" -> dir.toString)), Right(Where.Directory(dir)))
  }

  test("CASINO_INSTALLATION_DIR names it when no argument does") {
    assertEquals(from(args(), Map("CASINO_INSTALLATION_DIR" -> dir.toString)), Right(Where.Directory(dir)))
  }

  test("--installation-dir is read before CASINO_INSTALLATION_DIR") {
    val other = Fixtures.installationDir()
    assertEquals(from(args("--installation-dir" -> dir.toString), Map("CASINO_INSTALLATION_DIR" -> other.toString)), Right(Where.Directory(dir)))
  }

  test("with no directory, --installation names a local installation") {
    assertEquals(from(args("--installation" -> "dev-kind")), Right(Where.Local(root, Some("dev-kind"))))
  }

  test("with no directory and no installation, values are still read from beside the modules") {
    assertEquals(from(args()), Right(Where.Local(root, None)))
  }

  test("--installation equal to the settings' INSTALLATION is taken beside the directory") {
    assertEquals(from(args("--installation-dir" -> dir.toString, "--installation" -> "example")), Right(Where.Directory(dir)))
  }

  test("--installation differing from the settings' INSTALLATION is refused, naming both") {
    assertEquals(from(args("--installation-dir" -> dir.toString, "--installation" -> "elsewhere")),
      Left(s"--installation elsewhere is not example, which $dir/casino/settings.env names"))
  }

  test("a local installation's name beside a directory is refused: an installation is one or the other") {
    assertEquals(from(args("--installation-dir" -> dir.toString, "--installation" -> "dev-kind")),
      Left(s"dev-kind is a local installation (installation/overlays/dev-kind) and $dir is an installation's directory: name one"))
  }

  test("a directory with no settings is refused naming the path looked at") {
    val empty = Files.createTempDirectory("casino-installation-")
    assertEquals(from(args("--installation-dir" -> empty.toString)), Left(s"no installation's settings: ${empty.resolve("casino/settings.env")} does not exist"))
  }

  test("a local installation's paths are this repository's, and it has no lock") {
    val local = Where.Local(root, Some("dev-kind"))
    assertEquals(local.settings, Some(root.resolve("installation/overlays/dev-kind/settings.env")))
    assertEquals(local.values("goldvibe"), root.resolve("brands/goldvibe/values.json"))
    assertEquals(local.lock("goldvibe"), None)
    assertEquals(Where.Local(root, None).settings, None)
  }

  test("a directory's paths are under casino/ and tenants/") {
    val d = Where.Directory(dir)
    assertEquals(d.settings, Some(dir.resolve("casino/settings.env")))
    assertEquals(d.values("goldvibe"), dir.resolve("tenants/goldvibe/values.json"))
    assertEquals(d.lock("goldvibe"), Some(dir.resolve("tenants/goldvibe/modules.lock")))
    assertEquals(d.lock("payments"), Some(dir.resolve("tenants/payments/modules.lock")))
  }

  test("the tenants are the brands each place holds values for") {
    assert(Where.Local(root, None).tenants.contains("goldvibe"))
    assert(Where.Local(root, None).tenants.contains("guyanabet"))
    val d = Fixtures.installationDir(tenants = Map("goldvibe" -> Fixtures.goldvibeValues, "spinvibe" -> Fixtures.goldvibeValues.replace("\"goldvibe\"", "\"spinvibe\"")))
    Files.createDirectories(d.resolve("tenants/payments"))
    Files.writeString(d.resolve("tenants/payments/modules.lock"), """{"version":"0.3.0"}""")
    assertEquals(Where.Directory(d).tenants, Vector("goldvibe", "spinvibe"))
  }

  test("an installation is loaded from where it is: a directory's name is its settings' INSTALLATION") {
    val inst = Installation.load(Where.Directory(dir)).toOption.flatten.get
    assertEquals(inst.name, "example")
    assertEquals(inst.source, dir.resolve("casino/settings.env"))
    assertEquals(Installation.load(Where.Local(root, Some("dev-kind"))).toOption.flatten.map(_.name), Some("dev-kind"))
    assertEquals(Installation.load(Where.Local(root, None)), Right(None))
  }

  test("a directory whose settings name no INSTALLATION is refused") {
    val d = Fixtures.installationDir(settings = Vector("ORGANIZATION=eitheror"))
    assertEquals(Installation.load(Where.Directory(d)), Left(s"${d.resolve("casino/settings.env")}: INSTALLATION: an installation's settings name the installation"))
  }

  // ── the commands that name a brand, on a directory (spec 029 FR-005, FR-006; T009) ──────────────

  private def run(root: Path, argv: String*): (Int, Output.Collected) =
    val out = Output.Collected()
    (Main.run(Main.parse(argv), root, out, () => InMemoryControlPlane(), env = Map.empty), out)

  private val Versions = Seq("--modules", "casino", "--version", "core=0.3.0,casino=0.3.0")

  private def zone(z: String): String =
    Fixtures.goldvibeValues.replace("\"reporting-zone\": \"Africa/Johannesburg\"", s"\"reporting-zone\": \"$z\"")

  test("render reads the brand's values from the directory, and two directories render their own") {
    val a = Fixtures.installationDir(tenants = Map("goldvibe" -> zone("America/Sao_Paulo")))
    val b = Fixtures.installationDir(tenants = Map("goldvibe" -> zone("Europe/Malta")))
    val (ca, outA) = run(root, Seq("render", "goldvibe", "--installation-dir", a.toString, "--format", "json") ++ Versions*)
    val (cb, outB) = run(root, Seq("render", "goldvibe", "--installation-dir", b.toString, "--format", "json") ++ Versions*)
    assertEquals((ca, cb), (0, 0), (outA.lines ++ outA.errors ++ outB.lines ++ outB.errors).mkString("\n"))
    assert(outA.lines.mkString.contains("America/Sao_Paulo") && !outA.lines.mkString.contains("Africa/Johannesburg"), outA.lines.mkString)
    assert(outB.lines.mkString.contains("Europe/Malta"), outB.lines.mkString)
  }

  test("a brand the directory does not hold is refused naming the path looked at, though the repository keeps it") {
    val d = Fixtures.installationDir(tenants = Map.empty)
    val (code, out) = run(root, Seq("render", "goldvibe", "--installation-dir", d.toString) ++ Versions*)
    assertEquals(code, 1)
    assertEquals(out.lines.toVector, Vector(s"refused no values for 'goldvibe' in ${d.resolve("tenants/goldvibe/values.json")}", "calls: 0"))
  }

  test("values under tenants/<slug>/ naming another slug are refused") {
    val d = Fixtures.installationDir(tenants = Map("spinvibe" -> Fixtures.goldvibeValues))
    val (code, out) = run(root, Seq("render", "spinvibe", "--installation-dir", d.toString) ++ Versions*)
    assertEquals(code, 1)
    assert(out.lines.exists(l => l.contains("tenants/spinvibe/values.json") && l.contains("brand.slug")), out.lines.mkString("\n"))
  }

  test("validate <values> on a directory holds the directory's settings to research R9") {
    val d = Fixtures.installationDir(settings = Fixtures.exampleSettings :+ "CLOUD_ACCOUNT=somewhere")
    val (code, out) = run(root, "validate", d.resolve("tenants/goldvibe/values.json").toString, "--installation-dir", d.toString)
    assertEquals(code, 1)
    assert(out.lines.contains(s"refused ${d.resolve("casino/settings.env")}: CLOUD_ACCOUNT: set by the platform's own overlay and read by nothing here"), out.lines.mkString("\n"))
  }

  test("validate --all on a directory validates every tenant there and its settings, and not the repository's brands") {
    val d = Fixtures.installationDir(tenants = Map("goldvibe" -> Fixtures.goldvibeValues,
      "spinvibe" -> Fixtures.goldvibeValues.replace("\"goldvibe\"", "\"spinvibe\"")))
    val (code, out) = run(root, "validate", "--all", "--installation-dir", d.toString)
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.contains("valid values goldvibe") && out.lines.contains("valid values spinvibe"), out.lines.mkString("\n"))
    assert(!out.lines.contains("valid values guyanabet"), out.lines.mkString("\n"))
    assert(out.lines.contains(s"valid settings ${d.resolve("casino/settings.env")}"), out.lines.mkString("\n"))
    assert(out.lines.exists(_.startsWith("valid module core")), out.lines.mkString("\n"))
  }

  test("validate --all on a directory refuses a tenant's bad values and the settings' refused lines") {
    val d = Fixtures.installationDir(settings = Fixtures.exampleSettings :+ "TRUST_TEST_ADDRESS=true",
      tenants = Map("spinvibe" -> Fixtures.goldvibeValues))
    val (code, out) = run(root, "validate", "--all", "--installation-dir", d.toString)
    assertEquals(code, 1)
    assert(out.lines.exists(l => l.startsWith(s"refused ${d.resolve("tenants/spinvibe/values.json")}") && l.contains("brand.slug")), out.lines.mkString("\n"))
    assert(out.lines.contains(s"refused ${d.resolve("casino/settings.env")}: TRUST_TEST_ADDRESS: renamed TEST_INSTALLATION (spec 029 FR-019)"), out.lines.mkString("\n"))
  }

  test("validate --all on a directory checks each tenant's lock, a brand's and a shared project's (quickstart §2)") {
    val lock = """{"modules":{"core":"0.0.0-t1-1","casino":"0.0.0-t1-1"}}"""
    val d = Fixtures.installationDir(locks = Map("goldvibe" -> lock, "payments" -> """{"version":"0.0.0-t1-1"}"""))
    val (refusedCode, refused) = run(root, "validate", "--all", "--installation-dir", d.toString)
    assertEquals(refusedCode, 1)
    assert(refused.lines.contains(s"refused ${d.resolve("tenants/goldvibe/modules.lock")}: modules.core: '0.0.0-t1-1' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds"),
      refused.lines.mkString("\n"))
    assert(refused.lines.contains(s"refused ${d.resolve("tenants/payments/modules.lock")}: version: '0.0.0-t1-1' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds"),
      refused.lines.mkString("\n"))
    java.nio.file.Files.writeString(d.resolve("casino/settings.env"), (Fixtures.exampleSettings :+ "TEST_INSTALLATION=true").mkString("\n"))
    val (code, out) = run(root, "validate", "--all", "--installation-dir", d.toString)
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.contains(s"lock ${d.resolve("tenants/goldvibe/modules.lock")}: core 0.0.0-t1-1, casino 0.0.0-t1-1"), out.lines.mkString("\n"))
    assert(out.lines.contains(s"lock ${d.resolve("tenants/payments/modules.lock")}: version 0.0.0-t1-1"), out.lines.mkString("\n"))
    assertEquals(out.lines.last, "calls: 0")
  }

  test("validate --all on a directory refuses a tenant with a lock that is neither a brand (no values.json) nor a shared project") {
    val d = Fixtures.installationDir(settings = Fixtures.exampleSettings :+ "TEST_INSTALLATION=true",
      locks = Map("goldvbe" -> """{"modules":{"core":"0.0.0-t1-1"}}"""))
    val (code, out) = run(root, "validate", "--all", "--installation-dir", d.toString)
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.contains("refused tenants/goldvbe: neither a brand (no values.json) nor a shared project"), out.lines.mkString("\n"))
  }

  test("validate --all with no directory validates the repository's brands and dev-kind's settings") {
    val (code, out) = run(root, "validate", "--all")
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.contains("valid values goldvibe") && out.lines.contains("valid values guyanabet"), out.lines.mkString("\n"))
    assert(out.lines.contains("valid settings installation/overlays/dev-kind/settings.env"), out.lines.mkString("\n"))
  }

  // ── the project on an installation's directory (spec 029 FR-021, research R12; T010) ────────────

  private def withOrganization(org: Option[String]): Vector[String] =
    Fixtures.exampleSettings.filterNot(_.startsWith("ORGANIZATION=")) ++ org.map(o => s"ORGANIZATION=$o")

  test("on a directory, a brand's project is its slug in the organisation the settings name") {
    val d = Fixtures.installationDir(settings = withOrganization(Some("acme")))
    val inst = Installation.load(Where.Directory(d)).toOption.flatten.get
    assertEquals(Where.Directory(d).project("goldvibe", inst), Some("acme" -> "goldvibe"))
    assertEquals(Where.Local(root, Some("dev-kind")).project("goldvibe", Fixtures.devKind), None)
  }

  test("a directory's settings naming no ORGANIZATION are refused; a local installation's are not") {
    val inst = Installation("example", Map("INSTALLATION" -> "example"), Path.of("/x/casino/settings.env"))
    assertEquals(Settings.check(inst, onDirectory = true).map(_.toString),
      Vector("/x/casino/settings.env: ORGANIZATION: an installation's directory needs the organisation its projects are made in"))
    assertEquals(Settings.check(inst, onDirectory = false), Vector.empty)
  }

  /** `apply goldvibe` from the directory, its lock naming core and casino at the release 0.3.0 (spec 029 FR-008). */
  private def applying(d: Path, cp: InMemoryControlPlane, extra: String*): (Int, Output.Collected) =
    Files.writeString(d.resolve("tenants/goldvibe/modules.lock"), """{"modules":{"core":"0.3.0","casino":"0.3.0"}}""")
    val out = Output.Collected()
    val argv = Seq("apply", "goldvibe", "--installation-dir", d.toString, "--allow-unbuilt") ++ extra
    (Main.run(Main.parse(argv), Fixtures.released, out, () => cp, Some(InMemoryRealms()), env = Map.empty, recorder = Some(InMemoryRecorder(cp))), out)

  private def reporting = InMemoryControlPlane(hasGrants = true, installationJson = Some("""{"platformVersion":"0.18.0"}"""))

  test("apply on a directory with no ORGANIZATION is refused before any call") {
    val d = Fixtures.installationDir(settings = withOrganization(None))
    val cp = reporting
    val (code, out) = applying(d, cp)
    assertEquals(code, 1)
    assert(out.lines.contains(s"refused ${d.resolve("casino/settings.env")}: ORGANIZATION: an installation's directory needs the organisation its projects are made in"),
      out.lines.mkString("\n"))
    assertEquals(cp.calls, Vector.empty)
  }

  test("apply on a directory refuses an --organization other than the settings' ORGANIZATION") {
    val d = Fixtures.installationDir(settings = withOrganization(Some("acme")))
    val cp = reporting
    val (code, out) = applying(d, cp, "--organization", "eitheror")
    assertEquals(code, 1)
    assert(out.lines.contains(s"refused --organization eitheror is not acme, which ${d.resolve("casino/settings.env")} names"), out.lines.mkString("\n"))
    assertEquals(cp.calls, Vector.empty)
  }

  test("apply on a directory makes the brand's project, its slug, in the settings' ORGANIZATION") {
    val d = Fixtures.installationDir(settings = withOrganization(Some("acme")))
    val cp = reporting
    cp.createProject("goldvibe", "goldvibe", "acme")
    cp.setSecret("goldvibe", "tenant-values", Fixtures.CoreSecrets + ("st8-api-key" -> "test"))
    cp.deleteProject("goldvibe"); cp.tombstones.clear()
    val (code, out) = applying(d, cp, "--organization", "acme")
    assertEquals(code, 0, out.lines.mkString("\n"))
    assertEquals(cp.projects.get("goldvibe").map(_.organizationId), Some("acme"))
    assertEquals(cp.projects.keySet.toSet, Set("goldvibe"))
  }

  test("values push, hostnames and status on a directory use the slug's project, whatever --organization says when it agrees") {
    val d = Fixtures.installationDir(settings = withOrganization(Some("acme")))
    val cp = reporting
    cp.createProject("goldvibe", "goldvibe", "acme")
    def run(argv: String*): (Int, Output.Collected) =
      val out = Output.Collected()
      (Main.run(Main.parse(argv), root, out, () => cp, Some(InMemoryRealms()), env = Map.empty), out)
    val (push, pushed) = run("values", "push", "goldvibe", "--installation-dir", d.toString, "--organization", "acme")
    assertEquals(push, 0, pushed.lines.mkString("\n"))
    assert(pushed.lines.exists(_.startsWith("changed secret tenant-values of goldvibe set")), pushed.lines.mkString("\n"))
    val (status, shown) = run("status", "goldvibe", "--installation-dir", d.toString, "--organization", "acme")
    assertEquals(status, 0, shown.lines.mkString("\n"))
    assert(shown.lines.headOption.exists(_.startsWith("goldvibe (")), shown.lines.mkString("\n"))
    val (refused, out) = run("hostnames", "goldvibe", "--installation-dir", d.toString, "--organization", "other")
    assertEquals(refused, 1, out.lines.mkString("\n"))
  }


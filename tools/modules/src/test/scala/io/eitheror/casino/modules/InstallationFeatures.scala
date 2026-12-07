package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.ObjectMapper
import com.thinkmorestupidless.ankka.testkit.GherkinSuite

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/**
 * features/brands/installations.feature (spec 029) against the modules tool in local mode and an in-memory
 * control plane per installation: an installation's directory written to a temporary directory
 * (`Fixtures.installationDir`), dev-kind's settings in it, and goldvibe's values with one value of the
 * directory's own, so what was read from where shows in the project.
 */
class InstallationFeatures extends GherkinSuite("features/brands/installations.feature"):

  private val mapper = ObjectMapper()

  /** The control plane's report of itself: the platform the services' runtimes need (spec 031). */
  private val Reported = """{"platformVersion":"0.18.0"}"""

  /** The lock the background writes: builds of a test run, since no release is tagged (research, "No release has been tagged"). */
  private val Lock = """{"modules":{"core":"0.0.0-t1-1","casino":"0.0.0-t1-1"}}"""

  /** One installation: its directory and its control plane. */
  private final case class Installed(dir: Path, cp: InMemoryControlPlane)

  private var first: Installed  = null
  private var second: Installed = null
  private var root: Path        = Fixtures.released
  private var out               = Output.Collected()
  private var code              = -1

  /** goldvibe's values with the reporting zone `zone`, which this repository's goldvibe does not have. */
  private def values(zone: String): String =
    Fixtures.goldvibeValues.replace("\"reporting-zone\": \"Africa/Johannesburg\"", s"\"reporting-zone\": \"$zone\"")

  /** The installation's settings the background writes: dev-kind's as a directory holds them, marked for tests. */
  private val Settings = Fixtures.exampleSettings :+ "TEST_INSTALLATION=true"

  private def installation(zone: String): Installed =
    val dir = Fixtures.installationDir(settings = Settings, tenants = Map("goldvibe" -> values(zone)), locks = Map("goldvibe" -> Lock))
    Installed(dir, InMemoryControlPlane(hasGrants = true, installationJson = Some(Reported)))

  /** What the last run recorded on the brand's `platform.modules` through players, as the operator signed in (T023). */
  private var recorder = InMemoryRecorder()

  private def run(cp: InMemoryControlPlane, args: String*): Int =
    out = Output.Collected()
    recorder = InMemoryRecorder(cp)
    code = Main.run(Main.parse(args), root, out, () => cp, Some(InMemoryRealms()), env = Map.empty, recorder = Some(recorder))
    code

  /** The brand's project with its secret keys set, as `secrets` leaves it before the first apply. */
  private def withSecrets(cp: InMemoryControlPlane, slug: String): Unit =
    if cp.project(slug).isEmpty then cp.createProject(slug, slug, "eitheror")
    cp.setSecret(slug, "tenant-values", Fixtures.CoreSecrets + ("st8-api-key" -> "test"))

  /** The control plane's writes before the last apply began: what the test itself set up. */
  private var setUp = 0

  /** `apply <slug>` from the installation's directory: its lock decides the modules and their versions (T017). */
  private def applyFrom(at: Installed, slug: String): Int =
    withSecrets(at.cp, slug)
    setUp = at.cp.writes.size
    run(at.cp, "apply", slug, "--installation-dir", at.dir.toString, "--allow-unbuilt")

  private def lockOf(slug: String): java.nio.file.Path = first.dir.resolve(s"tenants/$slug/modules.lock")

  /** Writes a brand's lock naming `modules` in order. */
  private def lock(slug: String, modules: (String, String)*): Unit =
    Files.writeString(Files.createDirectories(lockOf(slug).getParent).resolve("modules.lock"),
      modules.map((m, v) => s""""$m":"$v"""").mkString("""{"modules":{""", ",", "}}"))

  /** The brand's lock with `module` at `version`, every other entry kept. */
  private def relock(slug: String, module: String, version: String): Unit =
    val now = mapper.readTree(Files.readString(lockOf(slug))).path("modules").properties().iterator().asScala.toVector.map(e => e.getKey -> e.getValue.asText())
    lock(slug, (if now.exists(_._1 == module) then now.map((m, v) => if m == module then m -> version else m -> v) else now :+ (module -> version))*)

  /** The image tags the services of `module` run at in `project`. */
  private def runningAt(cp: InMemoryControlPlane, project: String, module: String): Set[String] =
    val names = manifestOf(module).services.map(_.name).toSet
    cp.services(project).filter(s => names.contains(s.name)).flatMap(s => LockStatus.tag(s.image)).toSet

  private def manifestOf(module: String): ModuleManifest =
    ModuleManifest.load(root.resolve(s"modules/$module/module.json")).fold(rs => fail(rs.mkString), identity)

  private def rewriteSettings(lines: Vector[String]): Unit =
    Files.write(first.dir.resolve("casino/settings.env"), lines.asJava)

  private def tenantValues(cp: InMemoryControlPlane, project: String): Map[String, String] =
    cp.secretsBy.get(project).flatMap(_.get(BrandRender.TenantValues)).getOrElse(Map.empty)

  Given("an installation's directory holding the installation's settings, and the values and version lock of brand {string}") { (_: String) =>
    root = Fixtures.released
    first = installation("America/Sao_Paulo")
    second = null
  }

  When("the modules tool applies brand {string} naming the installation's directory") { (slug: String) =>
    applyFrom(first, slug)
  }

  Then("brand {string} runs with the values the installation's directory holds for it") { (slug: String) =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    val held = Values.load(first.dir.resolve(s"tenants/$slug/values.json"), Main.valuesView(Fixtures.root)).toOption.get
    val applied = tenantValues(first.cp, slug)
    held.values.foreach((k, v) => assertEquals(applied.get(k), Some(v), k))
    assertEquals(applied.get("reporting-zone"), Some("America/Sao_Paulo"))
  }

  Then("nothing about brand {string} is read from beside the modules") { (slug: String) =>
    // the repository's goldvibe has its own reporting zone; the project holds the directory's
    val beside = Values.load(Fixtures.root.resolve(s"brands/$slug/values.json"), Main.valuesView(Fixtures.root)).toOption.get
    assertNotEquals(tenantValues(first.cp, slug).get("reporting-zone"), beside.values.get("reporting-zone"))
    assert(!out.lines.exists(_.contains(s"brands/$slug")), out.lines.mkString("\n"))
  }

  When("the modules tool applies brand {string} naming no installation's directory") { (slug: String) =>
    // a repository that keeps the brand only in its installation's directory, as a real brand is kept
    root = Fixtures.withoutBrand(slug)
    withSecrets(first.cp, slug)
    run(first.cp, "apply", slug, "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino", "--version", "core=0.0.0-t1-1,casino=0.0.0-t1-1")
  }

  Then("it is refused, naming where it looked for the brand's values") { () =>
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.contains(s"refused no values for 'goldvibe' in ${root.resolve("brands/goldvibe/values.json")}"), out.lines.mkString("\n"))
    assertEquals(first.cp.servicesBy.get("goldvibe").map(_.size).getOrElse(0), 0)
  }

  Given("a second installation's directory holding other values for brand {string}") { (_: String) =>
    second = installation("Europe/Malta")
  }

  When("the modules tool applies brand {string} naming the second installation's directory") { (slug: String) =>
    applyFrom(second, slug)
  }

  Then("brand {string} runs there with the second installation's values") { (slug: String) =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    assertEquals(tenantValues(second.cp, slug).get("reporting-zone"), Some("Europe/Malta"))
    assert(second.cp.services(slug).nonEmpty)
  }

  Then("brand {string} on the first installation is unchanged") { (slug: String) =>
    assertEquals(first.cp.writes, Vector.empty)
    assertEquals(first.cp.project(slug), None)
  }

  private var local: InMemoryControlPlane = null

  Given("a local installation") { () =>
    local = InMemoryControlPlane(hasGrants = true, installationJson = Some(Reported))
  }

  When("the modules tool applies the example brand naming no installation's directory") { () =>
    withSecrets(local, "goldvibe")
    run(local, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino", "--version", "core=0.0.0-t1-1,casino=0.0.0-t1-1")
  }

  Then("the example brand is created using only what the local installation has") { () =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    val beside = Values.load(Fixtures.root.resolve("brands/goldvibe/values.json"), Main.valuesView(Fixtures.root)).toOption.get
    val applied = tenantValues(local, "goldvibe")
    beside.values.foreach((k, v) => assertEquals(applied.get(k), Some(v), k))
    // the installation's part of the values is dev-kind's, beside the modules
    assertEquals(applied.get("ingest-url"), Fixtures.devKind.get("INGEST_URL"))
    assert(local.services("goldvibe").nonEmpty)
  }

  // ── the version lock (T016 to T018) ───────────────────────────────────────

  Given("the version lock of brand {string} names the module {string} at version {string} and the module {string} at version {string}") {
    (slug: String, a: String, av: String, b: String, bv: String) => lock(slug, a -> av, b -> bv)
  }

  Then("brand {string} runs the module {string} at version {string} and the module {string} at version {string}") {
    (slug: String, a: String, av: String, b: String, bv: String) =>
      assertEquals(code, 0, out.lines.mkString("\n"))
      assertEquals(runningAt(first.cp, slug, a), Set(av))
      assertEquals(runningAt(first.cp, slug, b), Set(bv))
  }

  Then("each module applied is a fact on the brand's platform topic naming its version") { () =>
    val locked = mapper.readTree(Files.readString(lockOf("goldvibe"))).path("modules").properties().iterator().asScala.toVector
      .map(e => e.getKey -> e.getValue.asText())
    assertEquals(recorder.recorded.map(r => (r.slug, r.record.module, r.record.version)), locked.map((m, v) => ("goldvibe", m, v)))
    locked.foreach((m, v) => assert(out.lines.contains(s"recorded $m applied $v (platform.modules)"), out.lines.mkString("\n")))
  }

  Then("the module {string} is applied before the module {string}") { (a: String, b: String) =>
    val puts = first.cp.writes.drop(setUp).filter(_.startsWith(s"PUT /services/goldvibe/"))
    def at(m: String) = manifestOf(m).services.map(s => puts.indexOf(s"PUT /services/goldvibe/${s.name}")).filter(_ >= 0)
    assert(at(a).nonEmpty && at(b).nonEmpty, puts.mkString("\n"))
    assert(at(a).max < at(b).min, puts.mkString("\n"))
  }

  /** Each brand applied from its own lock in the installation's directory, running `module` at `version`. */
  private def runningFromLock(slugs: Vector[String], module: String, version: String): Unit =
    slugs.foreach { slug =>
      if slug != "goldvibe" then
        Files.writeString(Files.createDirectories(first.dir.resolve(s"tenants/$slug")).resolve("values.json"), values("America/Sao_Paulo").replace("goldvibe", slug))
      lock(slug, (if module == "core" then Vector("core" -> version) else Vector("core" -> "0.3.0", module -> version))*)
      assertEquals(applyFrom(first, slug), 0, out.lines.mkString("\n"))
    }

  Given("brand {string} and brand {string} both running the module {string} at version {string}") { (a: String, b: String, module: String, version: String) =>
    runningFromLock(Vector(a, b), module, version)
  }

  Given("the version lock of brand {string} changed to name the module {string} at version {string}") { (slug: String, module: String, version: String) =>
    relock(slug, module, version)
  }

  Then("brand {string} runs the module {string} at version {string}") { (slug: String, module: String, version: String) =>
    assertEquals(runningAt(first.cp, slug, module), Set(version), out.lines.mkString("\n"))
  }

  Given("brand {string} running the module {string} at version {string}") { (slug: String, module: String, version: String) =>
    runningFromLock(Vector(slug), module, version)
  }

  Given("the version lock of brand {string} names the module {string} at version {string}") { (slug: String, module: String, version: String) =>
    relock(slug, module, version)
  }

  When("the modules tool reads the status of brand {string} naming the installation's directory") { (slug: String) =>
    run(first.cp, "status", slug, "--installation-dir", first.dir.toString)
  }

  Then("the module {string} is reported as differing, naming version {string} and version {string}") { (module: String, a: String, b: String) =>
    assert(out.lines.contains(s"differs $module: running $a, locked $b"), out.lines.mkString("\n"))
  }

  Then("the status is refused") { () =>
    assertEquals(code, 1, out.lines.mkString("\n"))
  }

  Given("the version lock of brand {string} names the module {string} at a version outside its dependency range of the module {string}") {
    (slug: String, module: String, dependency: String) =>
      // the release v0.5.0 of this suite's repository has casino needing core >=0.5.0 <1.0.0 (Fixtures.released)
      lock(slug, dependency -> "0.3.0", module -> "0.5.0")
  }

  Then("the version lock is refused, naming the module {string} and the range") { (module: String) =>
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.contains(s"refused ${lockOf("goldvibe")}: modules.$module: $module 0.5.0 needs core >=0.5.0 <1.0.0; the lock names core 0.3.0"),
      out.lines.mkString("\n"))
  }

  Then("nothing is applied") { () =>
    assertEquals(first.cp.writes.drop(setUp), Vector.empty)
    assert(out.lines.contains("calls: 0"), out.lines.mkString("\n"))
  }

  Given("brand {string} running the module {string}") { (slug: String, module: String) =>
    runningFromLock(Vector(slug), module, "0.3.0")
  }

  Given("the version lock of brand {string} names the module {string} only") { (slug: String, module: String) =>
    lock(slug, module -> "0.3.0")
  }

  Then("the module {string} is reported as absent from the version lock") { (module: String) =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.contains(s"note module $module is running and absent from the lock: not removed"), out.lines.mkString("\n"))
    // reported before the first write of the apply
    assert(out.lines.indexOf(s"note module $module is running and absent from the lock: not removed") < out.lines.indexWhere(_.startsWith("changed ")),
      out.lines.mkString("\n"))
  }

  Then("the services of the module {string} still run at brand {string}") { (module: String, slug: String) =>
    val names = manifestOf(module).services.map(_.name)
    assertEquals(names.filterNot(n => first.cp.services(slug).exists(_.name == n)), Vector.empty)
    assert(!first.cp.writes.exists(_.startsWith("DELETE")), first.cp.writes.mkString("\n"))
  }

  Given("the installation's settings name the vendor") { () =>
    rewriteSettings(Settings :+ "VENDOR_URL=https://vendor.example.test")
  }

  When("the modules tool validates the values of brand {string} naming the installation's directory") { (slug: String) =>
    run(first.cp, "validate", first.dir.resolve(s"tenants/$slug/values.json").toString, "--installation-dir", first.dir.toString)
  }

  Then("the version lock is refused, naming the vendor as where versions are decided") { () =>
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.contains(s"refused ${lockOf("goldvibe")}: installation example has a vendor (https://vendor.example.test): the entitlement decides versions there"),
      out.lines.mkString("\n"))
  }

  Given("an installation marked for tests") { () =>
    rewriteSettings(Settings)
  }

  Given("an installation not marked for tests") { () =>
    rewriteSettings(Settings.filterNot(_.startsWith("TEST_INSTALLATION=")))
  }

  Given("the version lock of brand {string} names the module {string} at a build of a test run") { (slug: String, module: String) =>
    lock(slug, "core" -> "0.0.0-t7-2", module -> "0.0.0-t7-2")
  }

  Then("the version lock is admitted") { () =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.contains(s"lock ${lockOf("goldvibe")}: core 0.0.0-t7-2, casino 0.0.0-t7-2"), out.lines.mkString("\n"))
  }

  Then("the version lock is refused, naming the build and the test mark") { () =>
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.contains(s"refused ${lockOf("goldvibe")}: modules.core: '0.0.0-t7-2' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds"),
      out.lines.mkString("\n"))
  }

  // ── a shared project from its lock (T019) ─────────────────────────────────

  /** The sign-in address the shared payments' installation names, other than dev-kind's, so where it was read from shows. */
  private val SharedIssuer = "https://auth.installation.example.test"

  Given("the installation's directory holding a version lock for the shared payments at version {string}") { (version: String) =>
    Files.writeString(Files.createDirectories(first.dir.resolve("tenants/payments")).resolve("modules.lock"), s"""{"version":"$version"}""")
    rewriteSettings(Settings.map(l => if l.startsWith("KEYCLOAK_ISSUER_BASE=") then s"KEYCLOAK_ISSUER_BASE=$SharedIssuer" else l))
  }

  When("the modules tool applies the shared payments naming the installation's directory") { () =>
    run(first.cp, "apply", "shared/payments", "--installation-dir", first.dir.toString)
  }

  Then("the shared payments runs at version {string}") { (version: String) =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    val services = first.cp.services("payments")
    assert(services.nonEmpty)
    services.foreach(s => assertEquals(LockStatus.tag(s.image), Some(version), s.name))
    assert(out.lines.contains(s"lock ${first.dir.resolve("tenants/payments/modules.lock")}: version $version"), out.lines.mkString("\n"))
  }

  Then("its sign-in address is the one the installation's settings name") { () =>
    first.cp.servicesBy("payments").values.map(_.last).foreach { d =>
      val env = d.service.env.flatMap(e => e.value.map(e.name -> _)).toMap
      assertEquals(env.get("ANKKA_AUTH_STAFF_ISSUER"), Some(s"$SharedIssuer/realms/eitheror"), d.name)
    }
  }

  // ── facts stated once (T025 to T027) ──────────────────────────────────────

  Given("an installation that reports every condition for real money") { () =>
    first.cp.installationJson = Some(Fixtures.fixtureReport("fit"))
    // not marked for tests, so a real-money brand is checked at all, and so its lock names releases (FR-019);
    // dev-kind's Gigadat stub given its source addresses, so the casino's own conditions are met too (spec 034)
    rewriteSettings(Settings.filterNot(_.startsWith("TEST_INSTALLATION="))
      .map(l => if l.startsWith("GIGADAT_WEBHOOK_SOURCE_IPS=") then "GIGADAT_WEBHOOK_SOURCE_IPS=203.0.113.0/24" else l))
    lock("goldvibe", "core" -> "0.3.0", "casino" -> "0.3.0")
  }

  Given("the values of brand {string} mark it for real money") { (slug: String) =>
    val file = first.dir.resolve(s"tenants/$slug/values.json")
    Files.writeString(file, Files.readString(file).replace("\"realMoney\": false", "\"realMoney\": true"))
  }

  Then("the brand is fit, and each condition the installation reports names the installation as where it was read") { () =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    val conditions = out.lines.filter(_.trim.matches("^(met|failed|unknown) .*"))
    assert(conditions.forall(_.trim.startsWith("met")), conditions.mkString("\n"))
    // the platform's four from the control plane; the casino's two from the settings
    for c <- Vector("FR-035 the backups", "FR-036 the erasure of personal data", "FR-037 the retention of facts", "FR-038 the copies of its facts") do
      assert(conditions.exists(l => l.contains(c) && l.endsWith("(GET /installation)")), s"$c\n${conditions.mkString("\n")}")
    for c <- Vector("the payment provider's source addresses", "the test installation") do
      assert(conditions.exists(l => l.contains(c) && l.endsWith(s"(${first.dir.resolve("casino/settings.env")})")), s"$c\n${conditions.mkString("\n")}")
    assertEquals(first.cp.calls, Vector("GET /installation"))
  }

  Given("the installation's settings state the number of copies of its facts the installation keeps") { () =>
    rewriteSettings(Settings :+ "TOPIC_COPIES=3")
  }

  Then("the installation's settings are refused, naming the entry and where that fact is read") { () =>
    assertEquals(code, 1, out.lines.mkString("\n"))
    assert(out.lines.contains(s"refused ${first.dir.resolve("casino/settings.env")}: TOPIC_COPIES: broker.defaultCopies is reported at GET /installation; settings state no platform fact"),
      out.lines.mkString("\n"))
    assertEquals(first.cp.calls, Vector.empty)
  }

  Given("the installation's settings state no platform version") { () =>
    rewriteSettings(Settings)
    assert(!Settings.exists(_.startsWith("PLATFORM_VERSION=")))
  }

  When("the modules tool renders brand {string} naming the installation's directory without asking the installation") { (slug: String) =>
    out = Output.Collected()
    code = Main.run(Main.parse(Seq("render", slug, "--installation-dir", first.dir.toString)), root, out,
      () => fail("render asks no control plane"), env = Map.empty)
  }

  Then("what brand {string} would run is shown") { (slug: String) =>
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.contains(s"lock ${lockOf(slug)}: core 0.0.0-t1-1, casino 0.0.0-t1-1"), out.lines.mkString("\n"))
    assert(out.lines.exists(_.contains("wallet")), out.lines.mkString("\n"))
  }

  Then("whether the installation can run its modules is reported as not checked, because the installation was not asked") { () =>
    assertEquals(out.lines.last, "note the runtimes were not checked: no control plane was asked")
  }

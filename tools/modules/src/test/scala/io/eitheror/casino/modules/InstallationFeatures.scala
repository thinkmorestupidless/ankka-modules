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

  /** Scenarios a later task of spec 029 binds; each leaves this list when its task is built. */
  override protected def ranElsewhere: Map[String, String] = Vector(
    "applying a brand brings it to the modules and versions its version lock names" -> "T017, T023",
    "changing one brand's version lock moves that brand and leaves another brand untouched" -> "T017",
    "a brand running a version its version lock does not name is reported as differing, naming the module and both versions" -> "T018",
    "a version lock whose versions break a module's dependency range is refused before anything is applied" -> "T016",
    "a module running in a brand and absent from its version lock is reported and is not removed by applying" -> "T017",
    "a version lock on an installation the vendor serves is refused naming the vendor" -> "T016",
    "a shared project is applied at the version its own version lock names" -> "T019",
    "a fact the installation reports about itself is read from the installation and never from its settings" -> "T027",
    "an installation's settings restating a fact the installation reports are refused naming the entry" -> "T027",
    "a version lock naming a build rather than a release is admitted only on an installation marked for tests" -> "T016",
    "a brand rendered without asking the installation says whether the installation can run its modules was not checked" -> "T026"
  ).map((name, task) => name -> s"this suite, from spec 029 $task (not yet built)").toMap

  private val mapper = ObjectMapper()

  /** The control plane's report of itself: the platform the services' runtimes need (spec 031). */
  private val Reported = """{"platformVersion":"0.18.0"}"""

  /** The lock the background writes: builds of a test run, since no release is tagged (research, "No release has been tagged"). */
  private val Lock = """{"modules":{"core":"0.0.0-t1-1","casino":"0.0.0-t1-1"}}"""

  /** One installation: its directory and its control plane. */
  private final case class Installed(dir: Path, cp: InMemoryControlPlane)

  private var first: Installed  = null
  private var second: Installed = null
  private var root: Path        = Fixtures.applyRoot
  private var out               = Output.Collected()
  private var code              = -1

  /** goldvibe's values with the reporting zone `zone`, which this repository's goldvibe does not have. */
  private def values(zone: String): String =
    Fixtures.goldvibeValues.replace("\"reporting-zone\": \"Africa/Johannesburg\"", s"\"reporting-zone\": \"$zone\"")

  private def installation(zone: String): Installed =
    val dir = Fixtures.installationDir(settings = Fixtures.exampleSettings :+ "TEST_INSTALLATION=true",
      tenants = Map("goldvibe" -> values(zone)), locks = Map("goldvibe" -> Lock))
    Installed(dir, InMemoryControlPlane(hasGrants = true, installationJson = Some(Reported)))

  private def run(cp: InMemoryControlPlane, args: String*): Int =
    out = Output.Collected()
    code = Main.run(Main.parse(args), root, out, () => cp, Some(InMemoryRealms()), env = Map.empty)
    code

  /** The brand's project with its secret keys set, as `secrets` leaves it before the first apply. */
  private def withSecrets(cp: InMemoryControlPlane, slug: String): Unit =
    if cp.project(slug).isEmpty then cp.createProject(slug, slug, "eitheror")
    cp.setSecret(slug, "tenant-values", Fixtures.CoreSecrets + ("st8-api-key" -> "test"))

  /**
   * The modules and versions a tenant's lock names, as `--modules` and `--version`, for an apply that does
   * not yet read the lock (T017 makes `apply` read it, and these arguments are then refused beside it).
   */
  private def lockArgs(dir: Path, slug: String): Seq[String] =
    val modules = mapper.readTree(Files.readString(dir.resolve(s"tenants/$slug/modules.lock"))).path("modules").properties().asScala.toVector
      .map(e => e.getKey -> e.getValue.asText())
    Seq("--modules", modules.map(_._1).filterNot(_ == "core").mkString(","), "--version", modules.map((m, v) => s"$m=$v").mkString(","))

  private def applyFrom(at: Installed, slug: String): Int =
    withSecrets(at.cp, slug)
    run(at.cp, Seq("apply", slug, "--installation-dir", at.dir.toString, "--allow-unbuilt") ++ lockArgs(at.dir, slug)*)

  private def tenantValues(cp: InMemoryControlPlane, project: String): Map[String, String] =
    cp.secretsBy.get(project).flatMap(_.get(BrandRender.TenantValues)).getOrElse(Map.empty)

  Given("an installation's directory holding the installation's settings, and the values and version lock of brand {string}") { (_: String) =>
    root = Fixtures.applyRoot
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

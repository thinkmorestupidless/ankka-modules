package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.ObjectMapper

import java.nio.file.{Files, Path}

/**
 * A tenant's version lock (spec 029 FR-007, FR-008, FR-013, FR-019; research R2 to R4, R10): its schema
 * (`contracts/lock.schema.json`), the checks made before any call and in R4's order, the release manifests
 * read from the repository's tags, and builds on an installation marked for tests.
 */
class LockSuite extends munit.FunSuite:

  private val mapper = ObjectMapper()
  private val root   = Fixtures.released
  private val path   = Path.of("/installations/example/tenants/goldvibe/modules.lock")
  private val source = Path.of("/installations/example/casino/settings.env")

  private lazy val tree: Vector[ModuleManifest] =
    ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))._1

  private val releases = Lock.GitReleases(root)

  private def installation(lines: (String, String)*): Installation =
    Installation("example", (Vector("INSTALLATION" -> "example", "ORGANIZATION" -> "eitheror") ++ lines).toMap, source)

  private val marked   = installation("TEST_INSTALLATION" -> "true")
  private val unmarked = installation()

  private def lock(text: String): Lock = Lock.parse(path, text).fold(rs => fail(rs.mkString("\n")), identity)

  private def check(text: String, inst: Installation = unmarked, env: Map[String, String] = Map.empty, beside: Set[String] = Set.empty) =
    Lock.check(lock(text), tree, inst, env, releases, beside)

  private def refused(text: String, inst: Installation = unmarked, env: Map[String, String] = Map.empty, beside: Set[String] = Set.empty): Vector[String] =
    check(text, inst, env, beside).fold(identity, ms => fail(s"admitted: ${ms.map(_.name)}"))

  // ── the schema, as the contract writes it ──────────────────────────────────

  private def bySchema(text: String): Vector[String] = Lock.bySchema(mapper.readTree(text))

  test("the schema admits a brand's lock and a shared project's") {
    assertEquals(bySchema("""{"modules":{"core":"0.3.0","casino":"0.3.0"}}"""), Vector.empty)
    assertEquals(bySchema("""{"version":"0.3.0"}"""), Vector.empty)
    assertEquals(bySchema("""{"modules":{"core":"0.0.0-t12-1"}}"""), Vector.empty)
  }

  test("the schema refuses a key it does not name, at the top and in a shared project's lock") {
    assert(bySchema("""{"modules":{"core":"0.3.0"},"channel":"stable"}""").nonEmpty)
    assert(bySchema("""{"version":"0.3.0","modules":{"core":"0.3.0"}}""").nonEmpty)
    assert(bySchema("""{"version":"0.3.0","pinned":true}""").nonEmpty)
  }

  test("the schema refuses a brand's lock without core") {
    assert(bySchema("""{"modules":{"casino":"0.3.0"}}""").nonEmpty)
  }

  for bad <- Vector("1.4", "v1.4.0", "1.4.0-rc.1", "01.4.0", "0.0.0-t1", "0.1.0-t1-1", "latest") do
    test(s"the schema refuses a version of another form: '$bad'") {
      assert(bySchema(s"""{"modules":{"core":"$bad"}}""").nonEmpty)
      assert(bySchema(s"""{"version":"$bad"}""").nonEmpty)
    }

  test("the tool's copy of the schema is the contract's") {
    assertEquals(mapper.readTree(getClass.getResourceAsStream("/modules-lock.v1.json")),
      mapper.readTree(Fixtures.root.resolve("specs/029-installation-values/contracts/lock.schema.json").toFile))
  }

  // ── reading a lock ─────────────────────────────────────────────────────────

  test("a brand's lock is read in its order, releases and builds told apart") {
    val l = lock("""{"modules":{"core":"0.3.0","casino":"0.0.0-t12-3"}}""")
    assertEquals(l.entries, Lock.Entries.Brand(scala.collection.immutable.ListMap(
      "core" -> Lock.Version.Release("0.3.0"), "casino" -> Lock.Version.Build(12, 3))))
    assertEquals(l.summary, "core 0.3.0, casino 0.0.0-t12-3")
  }

  test("a shared project's lock is one version") {
    assertEquals(lock("""{"version":"0.3.0"}""").entries, Lock.Entries.Shared(Lock.Version.Release("0.3.0")))
  }

  test("a lock that is not JSON, or breaks the schema, is refused naming the entry") {
    assert(Lock.parse(path, "{").left.exists(_.exists(_.contains("not JSON"))))
    assertEquals(Lock.parse(path, """{"modules":{"core":"1.4"}}"""),
      Left(Vector("modules.core: '1.4' is not a version: <major>.<minor>.<patch>, or a build 0.0.0-t<run>-<attempt>")))
    assert(Lock.parse(path, """{"modules":{"core":"0.3.0"},"channel":"stable"}""").left.exists(_.exists(_.contains("channel"))))
  }

  test("a build whose run or attempt is too long to hold is refused naming the entry, as the schema's form is") {
    assertEquals(Lock.parse(path, """{"modules":{"core":"0.3.0","casino":"0.0.0-t99999999999999999999-1"}}"""),
      Left(Vector("modules.casino: '0.0.0-t99999999999999999999-1' is not a version: <major>.<minor>.<patch>, or a build 0.0.0-t<run>-<attempt>")))
    assertEquals(Lock.parse(path, """{"version":"0.0.0-t1-99999999999"}"""),
      Left(Vector("version: '0.0.0-t1-99999999999' is not a version: <major>.<minor>.<patch>, or a build 0.0.0-t<run>-<attempt>")))
  }

  test("a brand's lock without core is read, so the check refuses it in its order with the contract's words") {
    assert(Lock.parse(path, """{"modules":{"casino":"0.3.0"}}""").isRight)
  }

  // ── the checks, each alone (contracts/modules-tool.md) ─────────────────────

  test("a lock naming releases that agree is admitted, each manifest at its version, core first") {
    val ms = check("""{"modules":{"core":"0.3.0","casino":"0.3.0"}}""").fold(rs => fail(rs.mkString("\n")), identity)
    assertEquals(ms.map(_.name), Vector("core", "casino"))
    ms.flatMap(_.services).foreach(s => assert(s.image.endsWith(":0.3.0"), s.image))
  }

  test("a module no manifest describes is refused naming it") {
    assertEquals(refused("""{"modules":{"core":"0.3.0","nope":"0.3.0"}}"""), Vector("modules.nope: no manifest describes module 'nope'"))
  }

  test("a build of a module the working tree does not describe is refused as no manifest describing it") {
    assertEquals(refused("""{"modules":{"core":"0.0.0-t1-1","nope":"0.0.0-t1-1"}}""", marked), Vector("modules.nope: no manifest describes module 'nope'"))
  }

  test("a version with no tag is not a release") {
    assertEquals(refused("""{"modules":{"core":"0.9.0"}}"""), Vector("modules.core: '0.9.0' is not a release (no tag v0.9.0)"))
  }

  test("a build on an installation not marked for tests is refused naming the build and the mark") {
    assertEquals(refused("""{"modules":{"core":"0.0.0-t1-1"}}"""),
      Vector("modules.core: '0.0.0-t1-1' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds"))
  }

  test("a build on an installation marked for tests is admitted, read from the working tree with its images at the build") {
    val ms = check("""{"modules":{"core":"0.0.0-t1-1","casino":"0.0.0-t1-1"}}""", marked).fold(rs => fail(rs.mkString("\n")), identity)
    val treeCore = tree.find(_.name == "core").get
    assertEquals(ms.head.description, treeCore.description)
    assertEquals(ms.head.services.map(_.image), treeCore.services.map(_.image.replace(":0.0.0", ":0.0.0-t1-1")))
  }

  test("a lock without core is refused") {
    assertEquals(refused("""{"modules":{"casino":"0.3.0"}}"""), Vector("modules: core is required"))
  }

  test("a module whose dependency the lock leaves out is refused naming both") {
    assertEquals(refused("""{"modules":{"core":"0.4.0","public-api":"0.4.0"}}"""),
      Vector("modules.public-api: depends on casino, which the lock does not name"))
  }

  test("a version outside a dependency's range is refused naming the module, the range and the version the lock names") {
    assertEquals(refused("""{"modules":{"core":"0.3.0","casino":"0.5.0"}}"""),
      Vector("modules.casino: casino 0.5.0 needs core >=0.5.0 <1.0.0; the lock names core 0.3.0"))
  }

  for flag <- Vector("--modules", "--version", "--channel") do
    test(s"$flag beside a lock is refused: the lock decides the versions") {
      assertEquals(refused("""{"modules":{"core":"0.3.0"}}""", beside = Set(flag)),
        Vector("a version lock decides the versions; --version, --channel and --modules are not taken beside it"))
    }

  test("a lock on an installation whose settings name a vendor is refused naming the vendor") {
    assertEquals(refused("""{"modules":{"core":"0.3.0"}}""", installation("VENDOR_URL" -> "https://vendor.example.test")),
      Vector("installation example has a vendor (https://vendor.example.test): the entitlement decides versions there"))
  }

  test("a lock where ANKKA_VENDOR_URL names a vendor is refused naming it") {
    assertEquals(refused("""{"modules":{"core":"0.3.0"}}""", env = Map("ANKKA_VENDOR_URL" -> "https://vendor.test")),
      Vector("installation example has a vendor (https://vendor.test): the entitlement decides versions there"))
  }

  test("every refusal is reported together, in research R4's order") {
    val all = refused("""{"modules":{"public-api":"0.4.0","reporting":"0.0.0-t1-1","nope":"0.3.0","engagement":"0.9.0"}}""",
      installation("VENDOR_URL" -> "https://vendor.test"), beside = Set("--version"))
    assertEquals(all, Vector(
      "modules.nope: no manifest describes module 'nope'",
      "modules.reporting: '0.0.0-t1-1' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds",
      "modules.engagement: '0.9.0' is not a release (no tag v0.9.0)",
      "modules: core is required",
      "modules.public-api: depends on casino, which the lock does not name",
      "a version lock decides the versions; --version, --channel and --modules are not taken beside it",
      "installation example has a vendor (https://vendor.test): the entitlement decides versions there"
    ))
  }

  test("a dependency left out is refused before a range broken") {
    assertEquals(refused("""{"modules":{"core":"0.3.0","public-api":"0.4.0"}}"""), Vector(
      "modules.public-api: depends on casino, which the lock does not name",
      "modules.public-api: public-api 0.4.0 needs core >=0.4.0 <1.0.0; the lock names core 0.3.0"
    ))
  }

  // ── a release's manifest is its tag's ──────────────────────────────────────

  test("a release's manifest is read from its tag and rendered as the release renders it") {
    val atTag = ModuleManifest.parse(Fixtures.git(root, "show", "refs/tags/v0.4.0:modules/core/module.json")).fold(rs => fail(rs.mkString), identity)
    val expected = ReleaseRender.render(atTag, "0.4.0").fold(rs => fail(rs.mkString), identity)
    val ms = check("""{"modules":{"core":"0.4.0"}}""").fold(rs => fail(rs.mkString("\n")), identity)
    assertEquals(ms.head.description, Some("core at 0.4.0"))
    assertEquals(ms.head.json, expected)
  }

  test("each module is read at its own version's tag") {
    val ms = check("""{"modules":{"core":"0.3.0","casino":"0.4.0"}}""").fold(rs => fail(rs.mkString("\n")), identity)
    assertNotEquals(ms.head.description, Some("core at 0.4.0"))
    ms.find(_.name == "casino").get.services.foreach(s => assert(s.image.endsWith(":0.4.0"), s.image))
  }

  test("git is asked for the tag by its full name, so a branch named like a release is not read as one") {
    Fixtures.git(root, "branch", "-f", "v0.8.0")
    assertEquals(releases.manifest("core", "0.8.0"), Left(Lock.Missing.NoTag))
  }

  test("a repository with no such module at a tag says so, and one with no tag says that") {
    assertEquals(releases.manifest("nope", "0.3.0"), Left(Lock.Missing.NoModule))
    assertEquals(releases.manifest("core", "0.7.0"), Left(Lock.Missing.NoTag))
    assert(releases.manifest("core", "0.3.0").isRight)
    assert(releases.exists("0.3.0"))
    assert(!releases.exists("0.7.0"))
  }

  test("git's scratch file not made, or its output not read, is a refusal naming the tag, not a thrown exception") {
    val noScratch = Lock.GitReleases(root, scratch = () => throw java.io.IOException("No space left on device"))
    noScratch.manifest("core", "0.3.0") match
      case Left(Lock.Missing.Failed(why)) => assert(why.contains("refs/tags/v0.3.0") && why.contains("No space left on device"), why)
      case other                          => fail(s"not refused: $other")
    assert(!noScratch.exists("0.3.0"))
    val unread = Lock.GitReleases(root, stdout = _ => throw java.io.UncheckedIOException(java.io.IOException("Stream closed")))
    unread.manifest("core", "0.3.0") match
      case Left(Lock.Missing.Failed(why)) => assert(why.contains("refs/tags/v0.3.0") && why.contains("Stream closed"), why)
      case other                          => fail(s"not refused: $other")
  }

  // ── a dependency's range (research R4) ─────────────────────────────────────

  test("a range is space-separated bounds, each of >=, >, <= or <") {
    assertEquals(Lock.Range.admits(">=0.3.0 <1.0.0", "0.3.0"), Right(true))
    assertEquals(Lock.Range.admits(">=0.3.0 <1.0.0", "0.10.2"), Right(true))
    assertEquals(Lock.Range.admits(">=0.3.0 <1.0.0", "1.0.0"), Right(false))
    assertEquals(Lock.Range.admits(">=0.3.0 <1.0.0", "0.2.9"), Right(false))
    assertEquals(Lock.Range.admits(">0.3.0", "0.3.0"), Right(false))
    assertEquals(Lock.Range.admits("<=0.3.0", "0.3.0"), Right(true))
    assert(Lock.Range.admits("^0.3.0", "0.3.0").isLeft)
  }

  // ── a shared project's lock ────────────────────────────────────────────────

  test("a shared project's lock names one release, or a build on an installation marked for tests") {
    assertEquals(Lock.checkShared(lock("""{"version":"0.3.0"}"""), unmarked, Map.empty, releases), Right(Lock.Version.Release("0.3.0")))
    assertEquals(Lock.checkShared(lock("""{"version":"0.9.0"}"""), unmarked, Map.empty, releases), Left(Vector("version: '0.9.0' is not a release (no tag v0.9.0)")))
    assertEquals(Lock.checkShared(lock("""{"version":"0.0.0-t1-1"}"""), unmarked, Map.empty, releases),
      Left(Vector("version: '0.0.0-t1-1' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds")))
    assertEquals(Lock.checkShared(lock("""{"version":"0.0.0-t1-1"}"""), marked, Map.empty, releases), Right(Lock.Version.Build(1, 1)))
  }

  test("a brand's lock and a shared project's are not taken for each other") {
    assertEquals(Lock.checkShared(lock("""{"modules":{"core":"0.3.0"}}"""), unmarked, Map.empty, releases),
      Left(Vector("a shared project's lock names one version ({\"version\": …}), not modules")))
    assertEquals(refused("""{"version":"0.3.0"}"""), Vector("a brand's lock names its modules ({\"modules\": {…}}), core among them, not one version"))
  }

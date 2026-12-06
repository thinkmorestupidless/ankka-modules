package io.eitheror.casino.modules

/** Which runtimes a platform runs, and where its version is read (spec 031 contracts/runtime-check.md). */
class RuntimesSuite extends munit.FunSuite:

  test("a platform runs its own minor version and the one below; patch versions are not compared") {
    val table = Vector(
      ("0.18.0", "0.18.0", true), ("0.18.0", "0.18.3", true), ("0.18.0", "0.17.0", true),
      ("0.18.0", "0.16.3", false), ("0.18.0", "0.13.0", false), ("0.18.0", "0.19.0", false),
      ("0.16.3", "0.18.0", false), ("1.0.0", "0.18.0", false),
      ("0.18.0+3-abc-SNAPSHOT", "0.17.2", true), ("0.18.0", "0.17.0-SNAPSHOT", true)
    )
    table.foreach((platform, runtime, verdict) => assertEquals(Runtimes.supports(platform, runtime), verdict, s"$platform runs $runtime"))
  }

  test("every runtime is unsupported when the platform's version is not reported") {
    assertEquals(Runtimes.unsupported(None, Set("0.18.0", "0.17.0")), Set("0.18.0", "0.17.0"))
    assertEquals(Runtimes.unsupported(Some("0.18.0"), Set("0.18.0", "0.16.3")), Set("0.16.3"))
  }

  private val devKind = Installation("dev-kind", Map.empty, java.nio.file.Path.of("installation/overlays/dev-kind/settings.env"))

  test("the platform's version is read from GET /installation alone (spec 029 FR-020)") {
    val reporting = InMemoryControlPlane(installationJson = Some("""{"platformVersion":"0.18.0","backups":{}}"""))
    assertEquals(Runtimes.platform(Some(reporting)), Runtimes.Platform.Asked(Some("0.18.0"), "GET /installation"))
    val silent = InMemoryControlPlane(installationJson = Some("""{"backups":{}}"""))
    assertEquals(Runtimes.platform(Some(silent)), Runtimes.Platform.Asked(None, "GET /installation"))
    assertEquals(Runtimes.platform(Some(InMemoryControlPlane(installationJson = None))).version, None)
  }

  test("with no control plane asked the check is not made: a note, and nothing refused") {
    assertEquals(Runtimes.platform(None), Runtimes.Platform.NotAsked)
    assertEquals(Runtimes.refusal(devKind, Runtimes.Platform.NotAsked, Vector("core/wallet" -> "0.18.0")), Vector.empty)
    assertEquals(Runtimes.NotChecked, "note the runtimes were not checked: no control plane was asked")
  }

  test("the refusal names the platform, the runtimes and the services naming them, as the contract words it") {
    val lines = Runtimes.refusal(devKind, Runtimes.Platform.Asked(Some("0.16.3"), "GET /installation"),
      Vector("core/wallet" -> "0.18.0", "core/players" -> "0.18.0", "casino/game-provider" -> "0.18.0"))
    assertEquals(lines, Vector(
      "refused: the installation dev-kind runs platform 0.16.3, which cannot run runtime 0.18.0",
      "  (named by: core/wallet, core/players, casino/game-provider)",
      "  a platform runs runtimes of its own minor version and the one below"))
    val none = Runtimes.refusal(devKind, Runtimes.Platform.Asked(None, "GET /installation"), Vector("core/wallet" -> "0.18.0"))
    assertEquals(none.head, "refused: the installation dev-kind reports no platform version (from GET /installation)")
    assertEquals(Runtimes.refusal(devKind, Runtimes.Platform.Asked(Some("0.18.0"), "x"), Vector("core/wallet" -> "0.18.0")), Vector.empty)
  }

  test("a settings file stating the platform's version is refused, naming where it is reported") {
    val refused = Settings.check(devKind.copy(settings = Map("INSTALLATION" -> "dev-kind", "PLATFORM_VERSION" -> "0.18.0")))
    assertEquals(refused.map(r => r.key -> r.reason), Vector("PLATFORM_VERSION" -> "platformVersion is reported at GET /installation; settings state no platform fact"))
  }

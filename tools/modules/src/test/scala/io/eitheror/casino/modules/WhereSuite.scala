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

package io.eitheror.casino.modules

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** The repository the suites run in, and its fixtures (tests/fixtures). */
object Fixtures:
  val root: Path = Paths.get(sys.props.getOrElse("casino.root", ".")).toAbsolutePath.normalize

  /**
   * The repository as the suites that apply read it (spec 031 T029): `root`'s tree, but for a `dev-kind`
   * overlay that states `PLATFORM_VERSION=0.18.0`, the platform the services' runtimes need. `root`'s
   * overlay states what dev-kind runs today, which refuses them; this one is a fixture, not an
   * installation's. Built once, in a temporary directory, of links to `root` but for that one file.
   */
  lazy val applyRoot: Path = withPlatform("0.18.0")

  /** `root` with dev-kind's overlay stating `version` as its platform's, or stating none when it is None. */
  def withPlatform(version: String | Null): Path =
    val tmp = Files.createTempDirectory("casino-root-")
    def linkExcept(from: Path, to: Path, except: String): Unit =
      Files.list(from).iterator().asScala.filterNot(_.getFileName.toString == except)
        .foreach(e => Files.createSymbolicLink(to.resolve(e.getFileName.toString), e))
    linkExcept(root, tmp, "installation")
    val installation = Files.createDirectory(tmp.resolve("installation"))
    linkExcept(root.resolve("installation"), installation, "overlays")
    val overlays = Files.createDirectory(installation.resolve("overlays"))
    linkExcept(root.resolve("installation/overlays"), overlays, "dev-kind")
    val devKind = Files.createDirectory(overlays.resolve("dev-kind"))
    linkExcept(root.resolve("installation/overlays/dev-kind"), devKind, "settings.env")
    val settings = Files.readAllLines(root.resolve("installation/overlays/dev-kind/settings.env")).asScala.toVector
      .filterNot(_.trim.startsWith("PLATFORM_VERSION="))
    Files.write(devKind.resolve("settings.env"), (settings ++ Option(version).map(v => s"PLATFORM_VERSION=$v")).asJava)
    tmp.toFile.deleteOnExit()
    tmp

  /**
   * `applyRoot` holding no values for `slug` under `brands/`: a repository that does not keep that brand,
   * as a real brand kept only in its installation's directory is not kept beside the modules (spec 029 FR-002).
   */
  def withoutBrand(slug: String): Path =
    val tmp = Files.createTempDirectory("casino-root-")
    Files.list(applyRoot).iterator().asScala.filterNot(_.getFileName.toString == "brands")
      .foreach(e => Files.createSymbolicLink(tmp.resolve(e.getFileName.toString), e.toRealPath()))
    val brands = Files.createDirectory(tmp.resolve("brands"))
    Files.list(root.resolve("brands")).iterator().asScala.filterNot(_.getFileName.toString == slug)
      .foreach(e => Files.createSymbolicLink(brands.resolve(e.getFileName.toString), e))
    tmp.toFile.deleteOnExit()
    tmp

  /**
   * `root` with the given files beside the modules instead of its own: `installation/overlays/<INSTALLATION>/settings.env`
   * holding `settings`, and `brands/<slug>/values.json` per tenant (spec 029 SC-005: the same files in the repository).
   */
  def localRoot(settings: Vector[String], tenants: Map[String, String]): Path =
    val tmp = Files.createTempDirectory("casino-root-")
    Files.list(root).iterator().asScala.filterNot(e => Set("installation", "brands").contains(e.getFileName.toString))
      .foreach(e => Files.createSymbolicLink(tmp.resolve(e.getFileName.toString), e))
    val name = settings.find(_.trim.startsWith("INSTALLATION=")).map(_.trim.stripPrefix("INSTALLATION=")).getOrElse("example")
    Files.write(Files.createDirectories(tmp.resolve(s"installation/overlays/$name")).resolve("settings.env"), settings.asJava)
    tenants.foreach((slug, values) => Files.writeString(Files.createDirectories(tmp.resolve(s"brands/$slug")).resolve("values.json"), values))
    Files.createSymbolicLink(tmp.resolve("brands/_realm"), root.resolve("brands/_realm"))
    tmp.toFile.deleteOnExit()
    tmp

  /** Runs git in `dir` as the tool would, but with an identity and no signing or hooks of the machine's. */
  def git(dir: Path, args: String*): String =
    val p = ProcessBuilder((Seq("git", "-C", dir.toString, "-c", "user.name=casino", "-c", "user.email=casino@example.invalid",
      "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", "-c", "core.hooksPath=/dev/null") ++ args).asJava).redirectErrorStream(true).start()
    val text = String(p.getInputStream.readAllBytes())
    if p.waitFor() != 0 then throw AssertionError(s"git ${args.mkString(" ")}: $text")
    text

  /**
   * A repository with releases (spec 029 research R3, T002): `modules/` copied from `root` and committed once
   * per tag, in order, each tag `v<version>` holding `root`'s manifests with that tag's `changes` applied (a
   * path under the repository to a rewrite of its text); the working tree then holds `root`'s own manifests
   * again. Everything else links to `applyRoot`.
   */
  def taggedRoot(tags: Vector[(String, Map[String, String => String])]): Path =
    val tmp = Files.createTempDirectory("casino-released-")
    Files.list(applyRoot).iterator().asScala.filterNot(e => Set("modules", ".git").contains(e.getFileName.toString))
      .foreach(e => Files.createSymbolicLink(tmp.resolve(e.getFileName.toString), e.toRealPath()))
    def copyModules(): Unit =
      Files.walk(root.resolve("modules")).iterator().asScala.foreach { from =>
        val to = tmp.resolve(root.relativize(from).toString)
        if Files.isDirectory(from) then Files.createDirectories(to)
        else Files.copy(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
      }
    git(tmp, "init", "-q", "-b", "main")
    tags.foreach { (tag, changes) =>
      copyModules()
      changes.foreach((file, change) => Files.writeString(tmp.resolve(file), change(Files.readString(tmp.resolve(file)))))
      git(tmp, "add", "modules")
      git(tmp, "commit", "-q", "--allow-empty", "-m", tag)
      git(tmp, "tag", tag)
    }
    copyModules()
    tmp.toFile.deleteOnExit()
    tmp

  /**
   * The releases the lock's suites read: `v0.3.0` as the tree is; `v0.4.0` with core described differently, so a
   * test can tell which tag was read; `v0.5.0` with casino needing core `>=0.5.0 <1.0.0`.
   */
  lazy val released: Path = taggedRoot(Vector(
    "v0.3.0" -> Map.empty,
    "v0.4.0" -> Map("modules/core/module.json" -> ((t: String) => t.replaceFirst("\"description\": \"[^\"]*\"", "\"description\": \"core at 0.4.0\""))),
    "v0.5.0" -> Map("modules/casino/module.json" -> ((t: String) => t.replace("\">=0.3.0 <1.0.0\"", "\">=0.5.0 <1.0.0\"")))
  ))

  /** The core's secret keys with test values: players' six (spec 008 T075), as `secrets` would set them. */
  val CoreSecrets: Map[String, String] =
    Seq("realm-admin", "webhook-secret", "realm-secret", "email-token", "lookup-key", "merchant-key").map(k => s"players-$k" -> "test").toMap

  def manifest(name: String): Path = root.resolve("tests/fixtures/manifests").resolve(s"$name.json")

  def load(name: String): Manifest =
    Manifest.load(manifest(name)).fold(ps => throw AssertionError(ps.mkString("; ")), identity)

  def brand(name: String): BrandManifest = load(name).asInstanceOf[BrandManifest]

  def devKind: Installation = Installation.load(root, "dev-kind").fold(e => throw AssertionError(e), identity)

  /** goldvibe's values as this repository keeps them (the example brand). */
  def goldvibeValues: String = Files.readString(root.resolve("brands/goldvibe/values.json"))

  /** Lines no installation's settings may hold (spec 029 research R9), and the test mark, which a fixture sets itself. */
  private val NotCarried = Settings.Facts.keySet ++ Settings.Overlay ++ Set("PLATFORM_VERSION", "TRUST_TEST_ADDRESS", "TEST_INSTALLATION")

  /**
   * dev-kind's settings as an installation's directory would hold them (spec 029 quickstart §2): named
   * `example`, made in the organisation `eitheror`, with no line research R9 refuses and not marked for tests.
   */
  def exampleSettings: Vector[String] =
    Files.readAllLines(root.resolve("installation/overlays/dev-kind/settings.env")).asScala.toVector
      .filterNot(l => NotCarried.contains(l.trim.takeWhile(_ != '=')))
      .map(l => if l.trim.startsWith("INSTALLATION=") then "INSTALLATION=example" else l) :+ "ORGANIZATION=eitheror"

  /**
   * An installation's directory (spec 029 data-model.md) in a temporary directory: `casino/settings.env`
   * holding `settings`, and per tenant `tenants/<slug>/values.json` and, where `locks` names it,
   * `tenants/<name>/modules.lock`.
   */
  def installationDir(settings: Vector[String] = exampleSettings, tenants: Map[String, String] = Map("goldvibe" -> goldvibeValues),
      locks: Map[String, String] = Map.empty): Path =
    val dir = Files.createTempDirectory("casino-installation-")
    Files.createDirectories(dir.resolve("casino"))
    Files.write(dir.resolve("casino/settings.env"), settings.asJava)
    tenants.foreach((slug, values) => Files.writeString(Files.createDirectories(dir.resolve(s"tenants/$slug")).resolve("values.json"), values))
    locks.foreach((name, lock) => Files.writeString(Files.createDirectories(dir.resolve(s"tenants/$name")).resolve("modules.lock"), lock))
    dir.toFile.deleteOnExit()
    dir

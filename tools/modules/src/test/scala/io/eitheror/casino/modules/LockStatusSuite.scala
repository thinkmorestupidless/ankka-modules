package io.eitheror.casino.modules

import java.nio.file.Path

/** Research R6: what a tenant runs against its version lock, one line per difference (spec 029 FR-010). */
class LockStatusSuite extends munit.FunSuite:

  private val root = Fixtures.root
  private lazy val tree: Vector[ModuleManifest] = ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))._1
  private def module(name: String) = tree.find(_.name == name).get
  private val path = Path.of("/installations/example/tenants/goldvibe/modules.lock")

  private def lock(text: String): Lock = Lock.parse(path, text).fold(rs => fail(rs.mkString), identity)

  /** Every service of `modules` running at `version`'s image tag. */
  private def running(version: String, modules: String*): Map[String, String] =
    modules.flatMap(m => module(m).services.map(s => s.name -> s.image.replace(":0.0.0", s":$version"))).toMap

  test("the image tag is what follows the last colon after the last slash") {
    assertEquals(LockStatus.tag("europe-west1-docker.pkg.dev/eitheror/casino/wallet:0.3.0"), Some("0.3.0"))
    assertEquals(LockStatus.tag("localhost:5000/wallet:0.0.0-t1-1"), Some("0.0.0-t1-1"))
    assertEquals(LockStatus.tag("localhost:5000/wallet"), None)
  }

  test("a tenant running what its lock names has no line") {
    assertEquals(LockStatus.brand(lock("""{"modules":{"core":"0.3.0","casino":"0.3.0"}}"""), tree, running("0.3.0", "core", "casino")), Vector.empty)
  }

  test("a module running at another version differs, naming both versions") {
    assertEquals(LockStatus.brand(lock("""{"modules":{"core":"0.3.0","casino":"0.4.0"}}"""), tree, running("0.3.0", "core", "casino")),
      Vector("differs casino: running 0.3.0, locked 0.4.0"))
  }

  test("a module the lock names with none of its services running is missing") {
    assertEquals(LockStatus.brand(lock("""{"modules":{"core":"0.3.0","casino":"0.3.0"}}"""), tree, running("0.3.0", "core")),
      Vector("missing casino: locked 0.3.0, not running"))
  }

  test("a module running that the lock does not name is unlocked") {
    assertEquals(LockStatus.brand(lock("""{"modules":{"core":"0.3.0"}}"""), tree, running("0.3.0", "core", "engagement")),
      Vector("unlocked engagement: running 0.3.0"))
  }

  test("the three kinds together, the lock's modules in its order and then the unlocked") {
    val now = running("0.3.0", "core", "engagement") ++ running("0.2.0", "reporting")
    assertEquals(LockStatus.brand(lock("""{"modules":{"core":"0.4.0","casino":"0.3.0","reporting":"0.3.0"}}"""), tree, now), Vector(
      "differs core: running 0.3.0, locked 0.4.0",
      "missing casino: locked 0.3.0, not running",
      "differs reporting: running 0.2.0, locked 0.3.0",
      "unlocked engagement: running 0.3.0"
    ))
  }

  test("a module whose services run at two versions names both") {
    val casino = module("casino").services.map(_.name)
    val now = running("0.3.0", "core", "casino") + (casino.head -> s"x/${casino.head}:0.2.0")
    assertEquals(LockStatus.brand(lock("""{"modules":{"core":"0.3.0","casino":"0.3.0"}}"""), tree, now),
      Vector("differs casino: running 0.2.0, locked 0.3.0"))
  }

  test("a shared project: each service against the one version") {
    val shared = Vector("merchant", "psp-gateway", "ingest")
    val now = Map("merchant" -> "x/merchant:0.3.0", "psp-gateway" -> "x/psp-gateway:0.2.0")
    assertEquals(LockStatus.shared(Lock.Version.Release("0.3.0"), shared, now), Vector(
      "differs psp-gateway: running 0.2.0, locked 0.3.0",
      "missing ingest: locked 0.3.0, not running"
    ))
  }

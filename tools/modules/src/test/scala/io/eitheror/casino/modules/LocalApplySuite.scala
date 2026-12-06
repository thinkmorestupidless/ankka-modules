package io.eitheror.casino.modules

/** `apply <slug>` in local mode: the agent's order played by the tool (spec 021 T022, contracts/modules-tool.md). */
class LocalApplySuite extends munit.FunSuite:

  private val root    = Fixtures.applyRoot // dev-kind at platform 0.18.0 (spec 031 T029)
  private val secrets = "tools/modules/src/test/resources/secrets/goldvibe.secrets"

  private val realms = scala.collection.mutable.Map.empty[InMemoryControlPlane, InMemoryRealms]

  private def run(cp: InMemoryControlPlane, args: String*)(using env: Map[String, String] = Map.empty): (Int, Output.Collected) =
    val out  = Output.Collected()
    val code = Main.run(Main.parse(args), root, out, () => cp, Some(realms.getOrElseUpdate(cp, InMemoryRealms())), () => fail("no vendor in local mode"), env)
    (code, out)

  /** goldvibe's project with its secrets set, as an operator does once before the first apply of casino. */
  private def withSecrets(): InMemoryControlPlane =
    val cp = InMemoryControlPlane(hasGrants = true)
    cp.createProject("goldvibe", "Goldvibe", "eitheror")
    val (code, out) = run(cp, "secrets", "goldvibe", "--installation", "dev-kind", "--secrets", secrets)
    assertEquals(code, 0, out.errors.mkString)
    cp

  private def kind(w: String): String = w match
    case w if w.startsWith("POST /projects/") && w.endsWith("/grants") => "grants"
    case w if w.contains("/topics/")                                   => "topics"
    case w if w.contains("/secrets/")                                  => "secrets"
    case w if w.endsWith("/expose")                                    => "expose"
    case w if w.startsWith("PUT /services")                            => "services"
    case w if w.startsWith("POST /projects/")                          => "project"
    case w                                                              => w

  test("the core alone: project, values, then topics, services in manifest order, exposure, grants") {
    val cp = InMemoryControlPlane(hasGrants = true)
    cp.createProject("goldvibe", "Goldvibe", "eitheror")
    cp.setSecret("goldvibe", "tenant-values", Fixtures.CoreSecrets)
    val before = cp.writes.size
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--version", "core=0.3.0")
    assertEquals(code, 0, out.lines.mkString("\n"))
    assertEquals(cp.writes.drop(before).map(kind).distinct, Vector("secrets", "topics", "services", "expose", "grants"))
    assertEquals(cp.services("goldvibe").map(_.name), Vector("wallet", "players", "kyc", "responsible-gambling", "payouts", "attribution"))
    assert(cp.services("goldvibe").forall(_.image.endsWith(":0.3.0")))
  }

  test("core's services, waited for, come before any module's; each module after its dependencies") {
    val cp = withSecrets()
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino,reporting")
    assertEquals(code, 0, out.lines.mkString("\n"))
    val applied = cp.writes.filter(_.startsWith("PUT /services/")).map(_.split('/').last)
    assertEquals(applied, Vector("wallet", "players", "kyc", "responsible-gambling", "payouts", "attribution", "game-provider", "rewards", "reporting"))
    val casinoTopic = cp.writes.indexWhere(_.contains("/topics/casino.rounds"))
    assert(casinoTopic > cp.writes.indexWhere(_ == "PUT /services/goldvibe/attribution"), "casino's topics follow the core's services")
  }

  test("a second apply changes nothing") {
    val cp = withSecrets()
    run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino")
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino")
    assertEquals(code, 0)
    assert(out.lines.contains("changes: 0"), out.lines.mkString("\n"))
  }

  test("a module whose key tenant-values lacks is held, naming it, and so is every module depending on it") {
    val cp = InMemoryControlPlane(hasGrants = true)
    cp.createProject("goldvibe", "Goldvibe", "eitheror")
    cp.setSecret("goldvibe", "tenant-values", Map("st8-api-key" -> "test"))
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino")
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.exists(l => l.startsWith("note module core held: missing players-")), out.lines.mkString("\n"))
    assert(out.lines.exists(_.startsWith("note module casino held: its dependency core is held")), out.lines.mkString("\n"))
    assertEquals(cp.services("goldvibe"), Vector.empty)
  }

  test("an installation with a vendor is refused before any call, naming the vendor") {
    val cp = InMemoryControlPlane()
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind")(using Map("ANKKA_VENDOR_URL" -> "https://vendor.invalid"))
    assertEquals(code, 1)
    assert(out.lines.exists(l => l.startsWith("refused") && l.contains("https://vendor.invalid")), out.lines.mkString("\n"))
    assertEquals(cp.calls, Vector.empty)
  }

  test("a service contract/keys.md lists as not yet built is named with its module, for the refusal before any call") {
    // Every service the tree's manifests name is built (contract/keys.md's table is empty), so the table is given one.
    val v    = Values.load(root.resolve("brands/goldvibe/values.json"), Main.valuesView(root)).toOption.get
    val ms   = ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))._1
    val keys = Keys.load(root)
    val plan = BrandRender.plan(v, keys, ms, Vector("support"), Map.empty, Some(Fixtures.devKind)).toOption.get
    assertEquals(LocalApply.unbuilt(plan, keys), Vector.empty[(String, String)])
    val named = LocalApply.unbuilt(plan, keys.copy(notYetBuilt = Map("support-agent" -> "support")))
    assertEquals(named, Vector("support" -> "support-agent"))
  }

  test("--allow-unbuilt applies the not-yet-built services anyway") {
    val cp = withSecrets()
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt")
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(!out.lines.exists(_.startsWith("refused")), out.lines.mkString("\n"))
    assert(cp.services("goldvibe").map(_.name).contains("kyc"))
  }

  test("a real-money brand on dev-kind is refused before any write, naming each unmet fact") {
    val cp = InMemoryControlPlane()
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--values", "tools/modules/src/test/resources/values/goldvibe-real-money.json")
    assertEquals(code, 1)
    assert(out.lines.exists(_.contains("backups.target")), out.lines.mkString("\n"))
    assertEquals(cp.writes, Vector.empty)
  }

  test("a service never Ready fails the module naming it, and nothing after it is applied") {
    val cp = withSecrets()
    val v = Values.load(root.resolve("brands/goldvibe/values.json"), Main.valuesView(root)).toOption.get
    val ms = ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))._1
    val plan = BrandRender.plan(v, Keys.load(root), ms, Vector("casino"), Map.empty, Some(Fixtures.devKind)).toOption.get
    val never = (_: ControlPlane, _: String, name: String) => if name == "players" then Left("service players not Ready within 10m") else Right(LocalApply.Waited.Ready)
    val result = LocalApply.run(plan, v, Some(Fixtures.devKind), cp, LocalApply.Options("eitheror", ready = never))
    assertEquals(result.failure, Some("module core: service players not Ready within 10m"))
    assert(!cp.writes.exists(_.contains("game-provider")))
  }

  test("the wait ends at a paused service and at a failed one, at once: the paused one passes, the failed one fails naming it") {
    import com.thinkmorestupidless.ankka.controlplane.api.ServiceLifecycle
    val cp = withSecrets()
    run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "core"): Unit
    cp.lifecycles(("goldvibe", "players")) = ServiceLifecycle.Paused
    cp.lifecycles(("goldvibe", "wallet")) = ServiceLifecycle.Failed
    cp.lifecycles(("goldvibe", "responsible-gambling")) = ServiceLifecycle.UpdateInProgress
    val poll    = LocalApply.poll(every = java.time.Duration.ofMillis(10), within = java.time.Duration.ofMinutes(1))
    val started = System.nanoTime()
    assertEquals(poll(cp, "goldvibe", "players"), Right(LocalApply.Waited.Paused))
    assertEquals(poll(cp, "goldvibe", "wallet"), Left("service wallet Failed"))
    assert((System.nanoTime() - started) / 1_000_000 < 1000, "neither is waited out")
    val brief = LocalApply.poll(every = java.time.Duration.ofMillis(10), within = java.time.Duration.ofMillis(100))
    assert(brief(cp, "goldvibe", "responsible-gambling").isLeft, "a service still updating is waited for, up to the bound")
  }

  test("apply notes a paused service and goes on; a service applied with --allow-unbuilt is not waited for") {
    val cp = withSecrets()
    val v  = Values.load(root.resolve("brands/goldvibe/values.json"), Main.valuesView(root)).toOption.get
    val ms = ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))._1
    val plan   = BrandRender.plan(v, Keys.load(root), ms, Vector("core"), Map.empty, Some(Fixtures.devKind)).toOption.get
    val waited = scala.collection.mutable.ArrayBuffer.empty[String]
    val ready  = (_: ControlPlane, _: String, name: String) =>
      waited += name
      Right(if name == "players" then LocalApply.Waited.Paused else LocalApply.Waited.Ready)
    // Every core service is built since spec 007; the tree's keys are given an unbuilt one to apply around.
    val keys    = Keys.load(root).copy(notYetBuilt = Keys.load(root).notYetBuilt + ("payouts" -> "core"))
    val unbuilt = LocalApply.unbuilt(plan, keys).map(_._2).toSet
    val result  = LocalApply.run(plan, v, Some(Fixtures.devKind), cp, LocalApply.Options("eitheror", ready = ready, unwaited = unbuilt))
    assertEquals(result.failure, None)
    assertEquals(unbuilt, Set("payouts"))
    assert(waited.contains("players") && waited.intersect(unbuilt.toSeq).isEmpty, waited.mkString(", "))
    assert(result.notes.contains("service players is paused: not waited for"), result.notes.mkString("\n"))
    unbuilt.foreach(s => assert(result.notes.contains(s"service $s not waited for: applied without a build (--allow-unbuilt)"), result.notes.mkString("\n")))
    assert(cp.writes.exists(_.endsWith("/grants")), "the module goes on to its grants")
  }

  test("apply through Main of a module whose services are all built needs no --allow-unbuilt and waits for every one") {
    val cp = withSecrets()
    val (code, out) = run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--modules", "core")
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(!out.lines.exists(_.contains("not waited for: applied without a build")), out.lines.mkString("\n"))
  }

  test("status <slug> gives the fitness, then each module with its services, topics and grants") {
    val cp = withSecrets()
    run(cp, "apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino")
    val (code, out) = run(cp, "status", "goldvibe", "--installation", "dev-kind")
    assertEquals(code, 0)
    assert(out.lines.contains("real money: not fit (the brand does not take real money)"), out.lines.mkString("\n"))
    assertEquals(out.lines.filter(_.startsWith("module ")).toVector, Vector("module core", "module casino"))
    assert(out.lines.exists(_.trim.startsWith("game-provider: Ready")), out.lines.mkString("\n"))
  }

  test("a brand's realm and its operators' role are made once") {
    val cp = withSecrets()
    val realms = InMemoryRealms()
    def apply() =
      val out = Output.Collected()
      Main.run(Main.parse(Seq("apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt")), root, out, () => cp, Some(realms), () => fail("no vendor"), Map.empty)
      out.lines.toVector
    val first = apply()
    assert(first.contains("changed realm casino-goldvibe created"), first.mkString("\n"))
    assert(first.contains("changed role brand_goldvibe added to realm eitheror"))
    assert(!apply().exists(_.contains("realm casino-goldvibe created")))
  }

  test("a brand manifest is no longer applied: a brand is applied from its values") {
    val cp = InMemoryControlPlane()
    val (code, out) = run(cp, "apply", "tests/fixtures/manifests/goldvibe.json", "--installation", "dev-kind")
    assertEquals(code, 1)
    assert(out.lines.exists(_.contains("a brand is applied from its values")))
    assertEquals(cp.calls, Vector.empty)
  }

  /** `apply` against a root whose dev-kind overlay states `version` (spec 031 T029). */
  private def applyAt(version: String, cp: InMemoryControlPlane): (Int, Output.Collected) =
    val out  = Output.Collected()
    val code = Main.run(Main.parse(Seq("apply", "goldvibe", "--installation", "dev-kind", "--allow-unbuilt", "--modules", "casino")),
      Fixtures.withPlatform(version), out, () => cp, Some(InMemoryRealms()), () => fail("no vendor in local mode"), Map.empty)
    (code, out)

  test("a platform that cannot run the services' runtime refuses the apply before anything is deployed (spec 031)") {
    val cp = withSecrets()
    val before = cp.writes.size
    val (code, out) = applyAt("0.16.3", cp)
    assertEquals(code, 1, out.lines.mkString("\n"))
    assertEquals(out.lines.head, "refused: the installation dev-kind runs platform 0.16.3, which cannot run runtime 0.18.0")
    assert(out.lines(1).startsWith("  (named by: core/wallet, core/players,"), out.lines(1))
    assertEquals(out.lines(2), "  a platform runs runtimes of its own minor version and the one below")
    assertEquals(cp.writes.drop(before), Vector.empty)
  }

  test("a platform that runs the services' runtime applies them (spec 031)") {
    val cp = withSecrets()
    val (code, out) = applyAt("0.18.0", cp)
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(cp.services("goldvibe").nonEmpty)
  }

  // ── apply from a version lock (spec 029 FR-008, FR-009, T017) ───────────────

  private def directory(lock: Option[String]): java.nio.file.Path =
    Fixtures.installationDir(settings = Fixtures.exampleSettings :+ "TEST_INSTALLATION=true", locks = lock.map("goldvibe" -> _).toMap)

  private def applyFrom(dir: java.nio.file.Path, cp: InMemoryControlPlane, more: String*): (Int, Output.Collected) =
    val out  = Output.Collected()
    val code = Main.run(Main.parse(Seq("apply", "goldvibe", "--installation-dir", dir.toString, "--allow-unbuilt") ++ more), Fixtures.released, out,
      () => cp, Some(InMemoryRealms()), () => fail("no vendor in local mode"), Map.empty)
    (code, out)

  private def reported = InMemoryControlPlane(hasGrants = true, installationJson = Some("""{"platformVersion":"0.18.0"}"""))

  test("apply on an installation's directory without a lock is refused naming the lock's path, before any call") {
    val dir = directory(None)
    val cp  = reported
    val (code, out) = applyFrom(dir, cp)
    assertEquals(code, 1)
    assertEquals(out.lines.toVector, Vector(
      s"refused no version lock for 'goldvibe' in ${dir.resolve("tenants/goldvibe/modules.lock")}: a brand on an installation's directory is applied from its lock",
      "calls: 0"))
    assertEquals(cp.calls, Vector.empty)
  }

  test("apply from a lock refuses --modules and --version beside it, before any call") {
    val cp = reported
    val (code, out) = applyFrom(directory(Some("""{"modules":{"core":"0.3.0"}}""")), cp, "--modules", "casino", "--version", "casino=0.3.0")
    assertEquals(code, 1)
    assert(out.lines.exists(_.endsWith("a version lock decides the versions; --version, --channel and --modules are not taken beside it")), out.lines.mkString("\n"))
    assertEquals(cp.calls, Vector.empty)
  }

  test("apply from a lock applies exactly its modules at its versions and prints the lock's line") {
    val cp = reported
    cp.createProject("goldvibe", "goldvibe", "eitheror")
    cp.setSecret("goldvibe", "tenant-values", Fixtures.CoreSecrets)
    val (code, out) = applyFrom(directory(Some("""{"modules":{"core":"0.3.0"}}""")), cp)
    assertEquals(code, 0, out.lines.mkString("\n"))
    assert(out.lines.exists(_.startsWith("lock ") ), out.lines.mkString("\n"))
    val core = ModuleManifest.validateTree(Fixtures.root, ModuleManifest.ContractView.fromTree(Fixtures.root))._1.find(_.name == "core").get
    assertEquals(cp.services("goldvibe").map(_.name).toSet, core.services.map(_.name).toSet)
    cp.services("goldvibe").foreach(s => assert(s.image.endsWith(":0.3.0"), s.image))
  }

  test("the modules running and absent from the lock, by the manifests' order") {
    val ms = ModuleManifest.validateTree(Fixtures.root, ModuleManifest.ContractView.fromTree(Fixtures.root))._1
    val lock = Lock.parse(java.nio.file.Path.of("modules.lock"), """{"modules":{"core":"0.3.0"}}""").toOption.get
    val running = Set("players", "wallet") ++ ms.find(_.name == "engagement").get.services.map(_.name).take(1) ++ ms.find(_.name == "casino").get.services.map(_.name)
    assertEquals(LocalApply.unlocked(lock, ms, running), Vector("casino", "engagement"))
  }

  // ── a shared project from its lock (spec 029 FR-014, T019) ─────────────────

  private def shared(dir: java.nio.file.Path, cp: InMemoryControlPlane, argv: String*): (Int, Output.Collected) =
    val out  = Output.Collected()
    val code = Main.run(Main.parse(argv ++ Seq("--installation-dir", dir.toString)), Fixtures.released, out, () => cp, None,
      () => fail("no vendor in local mode"), Map.empty)
    (code, out)

  test("a shared project on an installation's directory without a lock is refused naming the lock's path, before any call") {
    val dir = directory(None)
    val cp  = reported
    val (code, out) = shared(dir, cp, "apply", "shared/payments")
    assertEquals(code, 1)
    assertEquals(out.lines.head,
      s"refused no version lock for 'payments' in ${dir.resolve("tenants/payments/modules.lock")}: a shared project on an installation's directory runs at its lock's version")
    assertEquals(cp.calls, Vector.empty)
  }

  test("status of a shared project compares each service with its lock's version and is refused on a difference") {
    val dir = directory(None)
    val lock = dir.resolve("tenants/payments/modules.lock")
    java.nio.file.Files.createDirectories(lock.getParent)
    java.nio.file.Files.writeString(lock, """{"version":"0.3.0"}""")
    val cp = reported
    assertEquals(shared(dir, cp, "apply", "shared/payments")._1, 0)
    // the shared project is made in the settings' organisation, granting to the directory's brands
    assertEquals(cp.projects.get("payments").map(_.organizationId), Some("eitheror"))
    val (same, sameOut) = shared(dir, cp, "status", "shared/payments")
    assertEquals(same, 0, sameOut.lines.mkString("\n"))
    assert(sameOut.lines.contains(s"lock $lock: version 0.3.0"), sameOut.lines.mkString("\n"))
    java.nio.file.Files.writeString(lock, """{"version":"0.4.0"}""")
    val (moved, movedOut) = shared(dir, cp, "status", "payments")
    assertEquals(moved, 1, movedOut.lines.mkString("\n"))
    assert(movedOut.lines.contains("differs merchant: running 0.3.0, locked 0.4.0"), movedOut.lines.mkString("\n"))
  }

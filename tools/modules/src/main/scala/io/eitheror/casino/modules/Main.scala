package io.eitheror.casino.modules

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * `ankka casino …` (tools/modules/README.md, spec 021 contracts/modules-tool.md). Exit 0 when done or valid,
 * 1 when refused or failed, 2 when the command itself is wrong.
 */
object Main:

  final case class Args(command: Vector[String], flags: Map[String, String], switches: Set[String])

  /**
   * Said when `apply` has just made the operators' realm: no one is in it yet, so the device code it waits on
   * next can be completed only once the Keycloak administrator has made its first `platform_admin` (research R7).
   */
  val NewOperatorsRealm: String =
    s"note realm ${Realm.OperatorsRealm} is new: the person signing in must already be a platform_admin in it, " +
      "made by the Keycloak administrator (locally local/guyanabet/operator-token.sh)"

  def parse(argv: Seq[String]): Args =
    val flags    = Map.newBuilder[String, String]
    val switches = Set.newBuilder[String]
    val command  = Vector.newBuilder[String]
    val Valued   = Set("--installation", Where.DirectoryFlag, "--organization", "--secrets", "--out", "--modules", "--version", "--channel", "--format", "--values")
    var i = 0
    while i < argv.length do
      argv(i) match
        case f if Valued.contains(f) && i + 1 < argv.length => flags += f -> argv(i + 1); i += 2
        case s if s.startsWith("--")                       => switches += s; i += 1
        case word                                          => command += word; i += 1
    Args(command.result(), flags.result(), switches.result())

  def main(argv: Array[String]): Unit =
    val out = Output.console
    sys.exit(run(parse(argv.toSeq), root(), out, () => HttpControlPlane.fromEnvironment()))

  def root(): Path = sys.env.get("CASINO_ROOT").orElse(sys.props.get("casino.root")).map(Paths.get(_)).getOrElse(Paths.get("").toAbsolutePath)

  /** Everything but the process: the tests call this with an in-memory control plane. */
  def run(args: Args, root: Path, out: Output, controlPlane: () => ControlPlane, realms: Option[RealmAdmin] = None,
      vendor: () => Vendor = () => PluginVendor.fromEnvironment(), env: Map[String, String] = sys.env,
      recorder: Option[ModuleRecorder] = None): Int =
    args.command match
      case Vector("render", slug)     => render(args, root, slug, out, controlPlane, vendor, env)
      case Vector("values", "push", slug) => BrandCommands.push(args, root, slug, out, controlPlane, vendor, env)
      case Vector("secrets", slug)    => BrandCommands.secrets(args, root, slug, out, controlPlane, env)
      case Vector("hostnames", slug)  => BrandCommands.hostnames(args, root, slug, out, controlPlane, env)
      case Vector("realm", slug)      => BrandCommands.realm(args, root, slug, out, realms, env)
      case Vector("validate") if args.switches.contains("--all") => validateAll(args, root, out, env)
      case Vector("validate", path) if path.endsWith("module.json") => validateModule(root, root.resolve(path), out)
      case Vector("validate", path) if path.endsWith("values.json") => validateValues(args, root, root.resolve(path), out, controlPlane, env)
      case Vector("validate", path)   => validate(args, root, root.resolve(path), out, controlPlane, env)
      // `apply shared/<project>` names the shared project's manifest (spec 029 contracts/modules-tool.md)
      case Vector("apply", shared) if shared.startsWith("shared/") && !shared.endsWith(".json") =>
        apply(args, root, root.resolve(shared).resolve("manifest.json"), out, controlPlane, env)
      case Vector("apply", slug) if !slug.endsWith(".json") => applyBrand(args, root, slug, out, controlPlane, realms, vendor, env, recorder)
      case Vector("apply", path)      => apply(args, root, root.resolve(path), out, controlPlane, env)
      // a brand where the place named holds its values (or where it cannot be read, so the brand's form refuses it)
      case Vector("status", slug) if !slug.endsWith(".json") && Where.from(args, env, root).fold(_ => true, w => Files.exists(w.values(slug))) =>
        statusBrand(args, root, slug, out, controlPlane, realms, env)
      case Vector("status", which)    => status(args, root, which.stripPrefix("shared/"), out, controlPlane, realms, env)
      case Vector("release", "render", tag) => releaseRender(args, root, tag, out)
      case Vector("schema-sync")      => SchemaSync.run(root, out, vendor)
      case Vector("recordings", "check") => Recordings.check(root, out)
      case Vector("specs", "established") => Established.check(root, out)
      case _ =>
        out.err(
          """usage: ankka casino validate <module.json | values.json> [--installation <name> | --installation-dir <dir>] [--real-money]
            |       ankka casino validate --all
            |       ankka casino render <slug> [--modules a,b] [--channel <c> | --version core=1.2.0,casino=1.1.0] [--installation <name> | --installation-dir <dir>] [--format json]
            |       ankka casino values push <slug> [--installation <name> | --installation-dir <dir> | --organization <tenant>]
            |       ankka casino secrets <slug> --secrets <file> [--installation <name> | --installation-dir <dir> | --organization <tenant>]
            |       ankka casino hostnames <slug> [--installation <name> | --installation-dir <dir> | --organization <tenant>]
            |       ankka casino realm <slug> [--installation <name> | --installation-dir <dir>] [--secrets <file>]
            |       ankka casino apply <slug> (--installation <name> | --installation-dir <dir>) [--modules a,b] [--version m=v,...] [--secrets <file>] [--allow-unbuilt]   (local mode only)
            |       ankka casino apply shared/<project>[/manifest.json] (--installation <name> | --installation-dir <dir>) [--secrets <file>]
            |       ankka casino status <slug | shared project> [--installation <name> | --installation-dir <dir>]
            |   --installation-dir <dir> (or CASINO_INSTALLATION_DIR): an installation's directory, holding casino/settings.env
            |   and tenants/<name>/values.json and modules.lock (the version lock, which then decides the modules and
            |   their versions); without it, installation/overlays/<name>/ and brands/<slug>/ here
            |       ankka casino release render <tag> --out <dir>
            |       ankka casino schema-sync
            |       ankka casino recordings check
            |       ankka casino specs established""".stripMargin)
        2

  /** One module manifest: the vendor's schema, then the contract's rules (spec 021 FR-002). No call. */
  private def validateModule(root: Path, path: Path, out: Output): Int =
    ModuleManifest.validate(path, ModuleManifest.ContractView.fromTree(root)) match
      case Left(refusals) =>
        refusals.foreach(r => out.line(s"refused ${root.relativize(path)}: $r")); out.line("calls: 0"); 1
      case Right(m) =>
        out.line(s"valid module ${m.name} (${m.kind}): ${m.services.size} services, ${m.topics.size} topics, ${m.configuration.size} keys")
        out.line("calls: 0"); 0

  def valuesView(root: Path): Values.View = Values.View(Keys.load(root), io.eitheror.casino.contract.Layout.Services.toSet)

  /**
   * One brand's values (spec 021 FR-003); with an installation, its settings (spec 029 R9) and the brand's lock;
   * for a brand taking real money (or `--real-money`), the core's requirements against what the control plane
   * reports at `GET /installation` (spec 029 FR-017), the only call `validate` makes, and none on an
   * installation marked for tests, which is refused first.
   */
  private def validateValues(args: Args, root: Path, path: Path, out: Output, controlPlane: () => ControlPlane, env: Map[String, String]): Int =
    Values.load(path, valuesView(root)) match
      case Left(refusals) =>
        refusals.foreach(r => out.line(s"refused ${shown(root, path)}: $r")); out.line("calls: 0"); 1
      case Right(v) =>
        place(args, root, out, env) match
          case Left(code) => code
          case Right((where, inst)) =>
            var asked: Option[Readiness.Facts] = None
            def facts = inst.map { _ => val f = Readiness.reported(controlPlane()); asked = Some(f); f }
            val refusals = BrandCommands.realMoney(v, v.slug, inst, facts, force = args.switches.contains("--real-money"))
            val calls = s"calls: ${asked.size}"
            if refusals.nonEmpty then
              refusals.foreach(r => out.line(s"refused ${shown(root, path)}: $r")); out.line(calls); 1
            else
              // the brand's lock on an installation's directory, when it has one (spec 029 FR-013, research R4)
              locked(root, where, inst, v.slug, out, env, decided(args)) match
                case Left(code) => code
                case Right(lock) =>
                  out.line(s"valid values ${v.slug}: ${v.values.size} values, ${v.secrets.size} secrets")
                  lock.foreach((l, _) => out.line(lockLine(root, l)))
                  inst.foreach(i => conditionLines(asked, i).foreach(out.line))
                  if asked.isEmpty then out.line(Runtimes.NotChecked)
                  out.line(calls); 0

  /**
   * The conditions for real money as checked: every one when the control plane was asked, each naming where it
   * was read; else the casino's own, from the settings, and a note that the platform's were not read.
   */
  def conditionLines(asked: Option[Readiness.Facts], i: Installation): Vector[String] = asked match
    case Some(f) => Readiness.conditions(f, Some(i)).map(c => s"  ${c.line}")
    case None    =>
      Readiness.settingConditions(i).map(c => s"  ${c.line}") :+
        s"  note the platform's facts were not read: no control plane was asked (${Readiness.Reported}; --real-money asks it)"

  // ── the brand's values and the modules (spec 021) ──────────────────────────

  /** The tree's manifests, every one valid, or the refusals printed. */
  def manifests(root: Path, out: Output): Either[Int, Vector[ModuleManifest]] =
    val (valid, refused) = ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))
    if refused.isEmpty then Right(valid)
    else
      refused.foreach((p, rs) => rs.foreach(r => out.line(s"refused ${root.relativize(p)}: $r")))
      Left(1)

  /**
   * Where the command reads an installation and its tenants (spec 029 research R1), the installation when one
   * is named, its settings held to research R9; every refusal printed, before any call.
   */
  def place(args: Args, root: Path, out: Output, env: Map[String, String]): Either[Int, (Where, Option[Installation])] =
    Where.from(args, env, root) match
      case Left(problem) => out.line(s"refused $problem"); out.line("calls: 0"); Left(1)
      case Right(where) =>
        Installation.load(where) match
          case Left(problem) => out.err(problem); Left(2)
          case Right(inst) =>
            val onDirectory = where.isInstanceOf[Where.Directory]
            val refused = inst.toVector.flatMap(Settings.check(_, onDirectory))
            // FR-021: on a directory with no vendor, --organization names the settings' ORGANIZATION or nothing
            val organization = for
              i      <- inst if onDirectory && LocalApply.local(i, env).isRight
              named  <- args.flags.get("--organization")
              stated <- i.organization if stated != named
            yield s"--organization $named is not $stated, which ${i.source} names"
            if refused.isEmpty && organization.isEmpty then Right(where -> inst)
            else
              refused.foreach(r => out.line(s"refused ${settingsRefusal(root, r)}"))
              organization.foreach(o => out.line(s"refused $o"))
              out.line("calls: 0"); Left(1)

  /** A refused line of a settings file, its path as a refusal names it. */
  def settingsRefusal(root: Path, r: Settings.Refusal): String = s"${shown(root, r.source)}: ${r.key}: ${r.reason}"

  /** A path as a refusal names it: relative to the repository when it is in it, else as it is. */
  def shown(root: Path, path: Path): Path = if path.startsWith(root) then root.relativize(path) else path

  /** The brand's values where `where` keeps them (`--values <file>` instead when given), valid, or the refusals printed. */
  def values(root: Path, where: Where, slug: String, out: Output, file: Option[String] = None): Either[Int, Values] =
    val path = file.map(root.resolve).getOrElse(where.values(slug))
    if !Files.exists(path) then { out.line(s"refused no values for '$slug' in $path"); out.line("calls: 0"); Left(1) }
    else
      Values.load(path, valuesView(root)).left.map { rs =>
        rs.foreach(r => out.line(s"refused ${shown(root, path)}: $r")); 1
      }.flatMap(v => if v.slug == slug then Right(v) else { out.line(s"refused ${shown(root, path)}: brand.slug: '${v.slug}' is not '$slug'"); Left(1) })

  /** The arguments given that a version lock decides instead (spec 029 FR-008). */
  def decided(args: Args): Set[String] = Lock.Decided.filter(args.flags.contains).toSet

  /**
   * The tenant's version lock where `where` keeps one (spec 029 FR-007, research R4), read and checked against
   * the manifests it names before any call, with those manifests at its versions: none beside the modules, and
   * none on an installation's directory without a lock unless `required`. Every refusal printed.
   */
  def locked(root: Path, where: Where, inst: Option[Installation], slug: String, out: Output, env: Map[String, String],
      beside: Set[String], required: Boolean = false): Either[Int, Option[(Lock, Vector[ModuleManifest])]] =
    (where.lock(slug), inst) match
      case (None, _) | (_, None) => Right(None)
      case (Some(path), Some(i)) =>
        if !Files.exists(path) then
          if !required then Right(None)
          else
            out.line(s"refused no version lock for '$slug' in $path: a brand on an installation's directory is applied from its lock")
            out.line("calls: 0"); Left(1)
        else
          def refuse(rs: Vector[String]) = { rs.foreach(r => out.line(s"refused ${shown(root, path)}: $r")); out.line("calls: 0"); 1 }
          for
            lock <- Lock.load(path).left.map(refuse)
            tree <- manifests(root, out)
            ms   <- Lock.check(lock, tree, i, env, Lock.GitReleases(root), beside).left.map(refuse)
          yield Some(lock -> ms)

  /** The `lock …` line: where the lock is and what it names. */
  def lockLine(root: Path, lock: Lock): String = s"lock ${shown(root, lock.path)}: ${lock.summary}"

  /**
   * `apply <slug> --installation <name> [--modules a,b] [--version m=v,…]`: local mode only (contracts/modules-tool.md).
   * Every refusal is found before the first write: the installation's vendor, the manifests, the values, and for
   * a real-money brand the core's requirements against `GET /installation` (spec 029 FR-015).
   */
  private def applyBrand(args: Args, root: Path, slug: String, out: Output, controlPlane: () => ControlPlane, realms: Option[RealmAdmin],
      vendor: () => Vendor, env: Map[String, String], recorder: Option[ModuleRecorder]): Int =
    val prepared = for
      (where, named) <- place(args, root, out, env)
      inst <- named.toRight { out.err("apply needs --installation <name> or --installation-dir <dir>: the installation the brand is applied to"); 2 }
      _    <- LocalApply.local(inst, env).left.map { e => out.line(s"refused $e"); out.line("calls: 0"); 1 }
      ms   <- manifests(root, out)
      v    <- values(root, where, slug, out, args.flags.get("--values"))
      // on an installation's directory the lock decides the modules and their versions (spec 029 FR-008)
      lock <- locked(root, where, Some(inst), slug, out, env, decided(args), required = where.isInstanceOf[Where.Directory])
      (named, from, vs) <- lock match
        case Some((l, at)) => Right((l.modules.keys.toVector, at, l.modules.map((m, v) => m -> v.text).toMap))
        case None =>
          val named = list(args, "--modules")
          BrandRender.ordered(named, ms).left.map { e => out.err(e); 2 }
            .flatMap(order => versions(args, order.map(_.name), vendor).left.map { e => out.err(e); 2 }).map(vs => (named, ms, vs))
      organization = where.project(slug, inst).map(_._1)
        .getOrElse(args.flags.get("--organization").orElse(env.get("ANKKA_ORGANIZATION")).getOrElse("eitheror"))
      keys  = Keys.load(root)
      replan = (i: Installation) => BrandRender.plan(v, keys, from, named, vs, Some(i), routes = ModuleManifest.ContractView.contractRoutes(root))
      plan <- replan(inst).left.map { e => out.err(e); 2 }
      _    <- LocalApply.unbuilt(plan, keys) match
        case unbuilt if unbuilt.isEmpty || args.switches.contains("--allow-unbuilt") => Right(())
        case unbuilt =>
          unbuilt.foreach((module, service) => out.line(s"refused service '$service' of module $module has no build: contract/keys.md lists it as not yet built"))
          out.line("note --allow-unbuilt applies them anyway, from whatever image the installation has")
          out.line("calls: 0")
          Left(1)
      supplied <- args.flags.get("--secrets").fold(Right(Map.empty))(f => SecretsFile.load(root.resolve(f))).left.map { e => out.err(e); 2 }
    yield (inst, v, plan, organization, supplied, LocalApply.unbuilt(plan, keys).map(_._2).toSet, lock.map(_._1), ms, replan)
    prepared match
      case Left(code) => code
      case Right((named, v, planned, organization, supplied, unbuilt, lock, tree, replan)) =>
        val cp = controlPlane()
        // what the control plane reports of the installation, read once and only past the test mark (spec 029 FR-019)
        lazy val reported = Readiness.reported(cp)
        val refusals = BrandCommands.realMoney(v, planned.project, Some(named), Some(reported))
        // the topics' retention as the installation reports it (spec 029 FR-015); the plan is otherwise the one checked
        lazy val inst = named.withReport(reported)
        lazy val plan = replan(inst).getOrElse(planned)
        // Held modules too: they are applied once their keys are set, on the same platform.
        lazy val runtimes = Runtimes.refusal(inst, Runtimes.platform(Some(cp)),
          plan.inOrder.flatMap(m => m.services.flatMap(d => d.service.runtime.map(s"${m.name}/${d.name}" -> _))))
        if refusals.nonEmpty then
          refusals.foreach(r => out.line(s"refused $r")); 1
        else if runtimes.nonEmpty then
          runtimes.foreach(out.line); out.line("calls: 0"); 1
        else
          lock.foreach { l =>
            out.line(lockLine(root, l))
            // spec 029 FR-009: a module running and absent from the lock is reported, never removed
            LocalApply.unlocked(l, tree, cp.services(plan.project).map(_.name).toSet)
              .foreach(m => out.line(s"note module $m is running and absent from the lock: not removed"))
          }
          val admin = realms.orElse(KeycloakAdmin.fromEnvironment(v.issuerBase, env).toOption)
          // spec 029 R7: from a lock that changes something, the person signed in by device code before the first
          // write, in an operators' realm made ready first (the realm step runs after the modules); what the lock
          // changes read now, before anything moves. A lock that changes nothing records nothing and signs no one in.
          val records = lock.map(l => ModuleRecorder.records(l, tree, cp.services(plan.project))).filter(_.nonEmpty)
          val early: Either[String, Vector[String]] = records.fold(Right(Vector.empty))(_ =>
            admin.fold(Right(Vector.empty))(a =>
              try Right(Realm.ensureOperators(a, Realm.operators(root)))
              catch
                case e: ControlPlaneError   => Left(s"realm ${Realm.OperatorsRealm}: ${e.message}")
                case e: java.io.IOException => Left(s"realm ${Realm.OperatorsRealm}: Keycloak could not be reached: ${e.getMessage}")))
          early.foreach(_.foreach { c =>
            out.line(s"changed $c")
            if c == s"realm ${Realm.OperatorsRealm} created" then out.line(NewOperatorsRealm)
          })
          val recording: Either[String, Option[(ControlPlane, String, String) => Option[Either[String, String]]]] =
            early.flatMap(_ => records.fold(Right(None)) { rs =>
              recorder.getOrElse(ModuleRecorder.fromEnvironment(v.issuerBase, env)).signIn(out)
                .map(s => Some(ModuleRecorder.recording(s, rs, v.slug)))
                .left.map(why => if why == ModuleRecorder.NoCliClient
                  then s"$why; run realm ${v.slug} first (it needs CASINO_KEYCLOAK_ADMIN_USERNAME and CASINO_KEYCLOAK_ADMIN_PASSWORD)"
                  else why)
            })
          recording match
            case Left(why) =>
              out.line(s"refused the operator's sign-in: $why")
              return 1
            case _ => ()
          val realm = admin.map(a => a -> (() => Realm.withPlayers(Realm.render(Realm.template(root), v.slug, BrandCommands.frontend(v, Some(inst))),
            BrandCommands.playersUrl(v, Some(inst)), supplied.getOrElse(s"${v.slug}-players", Map.empty))))
          val result = LocalApply.run(plan, v, Some(inst), cp, LocalApply.Options(organization, realm, () => Some(Realm.operators(root)), unwaited = unbuilt,
            backoffice = BrandCommands.backoffice(v, supplied), record = recording.toOption.flatten.getOrElse((_, _, _) => None)))
          result.changes.foreach(c => out.line(s"changed $c"))
          result.notes.foreach(n => out.line(s"note $n"))
          result.records.foreach(out.line)
          out.line(s"changes: ${early.fold(_ => 0, _.size) + result.changes.size}")
          result.failure match
            case Some(f) => out.line(s"failed $f"); 1
            case None    => if result.unrecorded then 1 else 0

  /**
   * `status <slug>`: the installation's fitness for real money, then each module (`--modules`, else every
   * module with a service in the project) with its services, topics and grants, then the realm. Locally from
   * the control plane; through a vendor the module entity is the agent's, read in ankka-vendor's console.
   */
  private def statusBrand(args: Args, root: Path, slug: String, out: Output, controlPlane: () => ControlPlane, realms: Option[RealmAdmin],
      env: Map[String, String]): Int =
    (for
      (where, inst) <- place(args, root, out, env)
      ms <- manifests(root, out)
      v  <- values(root, where, slug, out, args.flags.get("--values"))
      lock <- locked(root, where, inst, slug, out, env, Set.empty)
    yield (where, inst, ms, v, lock.map(_._1))) match
      case Left(code) => code
      case Right((where, inst, ms, v, lock)) =>
        val cp      = controlPlane()
        // on a directory, the slug in the settings' organisation (FR-021); else the vendor's tenant project when --organization names one
        val tenant  = if where.isInstanceOf[Where.Directory] then None else args.flags.get("--organization")
        val project = Values.tenantProject(v.slug, tenant)
        val running = cp.services(project).map(_.name).toSet
        val named = list(args, "--modules") match
          case Vector() => ms.filter(m => m.name != "core" && m.services.exists(s => running.contains(s.name))).map(_.name)
          case listed   => listed
        val facts = BrandCommands.facts(inst, cp)
        BrandRender.plan(v, Keys.load(root), ms, named, Map.empty, inst.map(i => facts.fold(i)(i.withReport)), tenant, ModuleManifest.ContractView.contractRoutes(root)) match
          case Left(e) => out.err(e); 2
          case Right(plan) =>
            out.line(s"$project (${v.name})")
            facts match
              case Some(f) =>
                val conditions = Readiness.conditions(f, inst)
                out.line(s"real money: ${if Readiness.fit(conditions) then "fit" else "not fit"}${if v.realMoney then "" else " (the brand does not take real money)"}")
                conditions.foreach(c => out.line(s"  ${c.line}"))
              case None => out.line("real money: n/a (no installation named)")
            if inst.exists(i => LocalApply.local(i, env).isLeft) then
              out.line("modules: the module entity is the vendor's agent's (GET /vendor/modules); the control plane's view follows")
            // spec 029 FR-010: what the project runs against the lock, after the status's own lines
            def againstLock(): Int = lock.fold(0) { l =>
              out.line(lockLine(root, l))
              val differences = LockStatus.brand(l, ms, cp.services(project).map(s => s.name -> s.image).toMap)
              differences.foreach(out.line)
              if differences.nonEmpty then 1 else 0
            }
            if cp.project(project).isEmpty then { out.line("project: absent"); return againstLock() }
            plan.inOrder.foreach { m =>
              out.line(s"module ${m.name}${if m.missing.nonEmpty then s" held: missing ${m.missing.mkString(", ")}" else ""}")
              val legacy = Plan(project, v.name, m.topics, m.services, m.exposed, Vector.empty, m.grantsMade, m.grantsReceived, None)
              Status.body(legacy, cp).foreach(l => out.line(s"  $l"))
            }
            Status.realmLines(Some(s"casino-${v.slug}"), project, realms).foreach(out.line)
            againstLock()

  def list(args: Args, flag: String): Vector[String] =
    args.flags.get(flag).toVector.flatMap(_.split(',').map(_.trim).filter(_.nonEmpty))

  /** `--version core=1.2.0,casino=1.1.0`, or every named module's version on `--channel` at the vendor. */
  def versions(args: Args, modules: Vector[String], vendor: () => Vendor): Either[String, Map[String, String]] =
    (args.flags.get("--version"), args.flags.get("--channel")) match
      case (Some(_), Some(_)) => Left("--version and --channel are one or the other")
      case (Some(_), None) =>
        val pairs = list(args, "--version").map(_.split('=') match
          case Array(m, v) => Right(m -> v.stripPrefix("v"))
          case other       => Left(s"--version: '${other.mkString("=")}' is not <module>=<version>"))
        pairs.collectFirst { case Left(e) => e }.toLeft(pairs.collect { case Right(p) => p }.toMap)
      case (None, Some(channel)) =>
        val v = vendor()
        val found = modules.map(m => v.channelVersion(m, channel).map(m -> _))
        found.collectFirst { case Left(e) => e }.toLeft(found.collect { case Right(p) => p }.toMap)
      case (None, None) => Right(Map.empty)

  /**
   * `render <slug>`: what the agent would apply, for a person to read before anything runs (FR-005). No call but
   * the vendor's for a channel. From a version lock (spec 029 FR-011): its modules at its versions, the `lock …`
   * line, and, when a control plane is named (`ANKKA_URL`), what would change in the project, from the reads
   * `status` makes.
   */
  private def render(args: Args, root: Path, slug: String, out: Output, controlPlane: () => ControlPlane, vendor: () => Vendor,
      env: Map[String, String]): Int =
    place(args, root, out, env) match
      case Left(code) => code
      case Right((where, installation)) =>
        val result = for
          ms   <- manifests(root, out)
          v    <- values(root, where, slug, out)
          lock <- locked(root, where, installation, slug, out, env, decided(args))
          keys  = Keys.load(root)
          (named, from, vs) <- lock match
            case Some((l, at)) => Right((l.modules.keys.toVector, at, l.modules.map((m, v) => m -> v.text).toMap))
            case None =>
              val named = list(args, "--modules")
              BrandRender.ordered(named, ms).left.map { e => out.err(e); 2 }
                .flatMap(order => versions(args, order.map(_.name), vendor).left.map { e => out.err(e); 2 }).map(vs => (named, ms, vs))
          // on a directory the project is the slug (FR-021); else the vendor's tenant project when --organization names one
          tenant = if where.isInstanceOf[Where.Directory] then None else args.flags.get("--organization")
          plan <- BrandRender.plan(v, keys, from, named, vs, installation,
                    tenant, ModuleManifest.ContractView.contractRoutes(root)).left.map { e => out.err(e); 2 }
        yield (plan, lock.map(_._1), ms)
        result match
          case Left(code) => code
          case Right((plan, lock, ms)) =>
            if args.flags.get("--format").contains("json") then out.line(PlanJson.render(plan))
            else
              lock.foreach(l => out.line(lockLine(root, l)))
              PlanText.lines(plan).foreach(out.line)
              val asked = lock.filter(_ => env.get("ANKKA_URL").exists(_.trim.nonEmpty)).map { l =>
                val cp = controlPlane()
                val differences = LockStatus.brand(l, ms, cp.services(plan.project).map(s => s.name -> s.image).toMap)
                out.line(s"against ${plan.project}: ${if differences.isEmpty then "nothing would change" else s"${differences.size} would change"}")
                differences.foreach(d => out.line(s"  $d"))
              }
              // spec 029 FR-020: the platform's version is the control plane's alone; render asks it nothing more
              if asked.isEmpty then out.line(Runtimes.NotChecked)
            0

  /** `release render <version> --out <dir>`: what release.yml publishes (spec 021 T013). */
  private def releaseRender(args: Args, root: Path, tag: String, out: Output): Int =
    (ReleaseRender.version(tag), args.flags.get("--out")) match
      case (Left(problem), _) => out.err(problem); 2
      case (_, None)          => out.err("release render needs --out <dir>"); 2
      case (Right(version), Some(dir)) =>
        ReleaseRender.all(root, version, root.resolve(dir)) match
          case Left(refusals) =>
            refusals.foreach((file, r) => out.line(s"refused $file: $r")); 1
          case Right(files) =>
            files.foreach(f => out.line(s"rendered ${f.getFileName.toString.stripSuffix(".json")} $version ${root.relativize(f)}")); 0

  /**
   * Every manifest under modules/, and every brand's values and the installation's settings where they are
   * kept: beside the modules, `brands/` and each local overlay's settings (the CI's check); with an
   * installation's directory, every tenant under it and its settings, so the installation's repository can
   * run it as its own check (spec 029 FR-006).
   */
  private def validateAll(args: Args, root: Path, out: Output, env: Map[String, String]): Int =
    Where.from(args, env, root) match
      case Left(problem) => out.line(s"refused $problem"); out.line("calls: 0"); 1
      case Right(where) =>
        val (valid, refused) = ModuleManifest.validateTree(root, ModuleManifest.ContractView.fromTree(root))
        valid.foreach(m => out.line(s"valid module ${m.name} (${m.kind}): ${m.services.size} services, ${m.topics.size} topics"))
        refused.foreach((p, rs) => rs.foreach(r => out.line(s"refused ${root.relativize(p)}: $r")))
        val view = valuesView(root)
        val brands = where.tenants.map { s =>
          val path = where.values(s)
          path -> Values.load(path, view).flatMap(v => if v.slug == s then Right(v) else Left(Vector(ModuleManifest.Refusal("brand.slug", s"'${v.slug}' is not '$s'"))))
        }
        brands.foreach {
          case (_, Right(v))    => out.line(s"valid values ${v.slug}")
          case (path, Left(rs)) => rs.foreach(r => out.line(s"refused ${shown(root, path)}: $r"))
        }
        // spec 029: each tenant's lock on an installation's directory, a brand's and a shared project's
        val locksOk = Installation.load(where).toOption.flatten.filter(_ => where.isInstanceOf[Where.Directory]).toVector.flatMap { inst =>
          val releases = Lock.GitReleases(root)
          val brandLocks = where.tenants.flatMap(t => where.lock(t).filter(Files.exists(_))).map { path =>
            path -> Lock.load(path).flatMap(l => Lock.check(l, valid, inst, env, releases, Set.empty).map(_ => l))
          }
          val sharedLocks = sharedTenants(root, where).map { (_, path) =>
            path -> Lock.load(path).flatMap(l => Lock.checkShared(l, inst, env, releases).map(_ => l))
          }
          val checked = (brandLocks ++ sharedLocks).map {
            case (_, Right(l))    => out.line(lockLine(root, l)); true
            case (path, Left(rs)) => rs.foreach(r => out.line(s"refused ${shown(root, path)}: $r")); false
          }
          // a lock that is neither a brand's nor a shared project's: most likely a tenant's name mistyped
          val stray = strayTenants(root, where).map { name =>
            out.line(s"refused tenants/$name: neither a brand (no values.json) nor a shared project"); false
          }
          checked ++ stray
        }
        val settings = where match
          case Where.Directory(_) => Vector(Installation.load(where).map(_.toVector))
          case Where.Local(_, _)  => localInstallations(root).map(n => Installation.load(root, n).map(Vector(_)))
        val settingsOk = settings.map {
          case Left(problem) => out.line(s"refused $problem"); false
          case Right(insts) => insts.forall { i =>
            Settings.check(i, where.isInstanceOf[Where.Directory]) match
              case Vector() => out.line(s"valid settings ${shown(root, i.source)}"); true
              case rs       => rs.foreach(r => out.line(s"refused ${settingsRefusal(root, r)}")); false
          }
        }
        out.line("calls: 0")
        if refused.isEmpty && brands.forall(_._2.isRight) && settingsOk.forall(identity) && locksOk.forall(identity) then 0 else 1

  /** The shared projects an installation's directory keeps a lock for: `tenants/<project>/modules.lock` of a project under `shared/`. */
  def sharedTenants(root: Path, where: Where): Vector[(String, Path)] =
    val shared = root.resolve("shared")
    if !Files.isDirectory(shared) then Vector.empty
    else
      Files.list(shared).iterator().asScala.toVector.filter(d => Files.exists(d.resolve("manifest.json"))).map(_.getFileName.toString).sorted
        .flatMap(p => where.lock(p).filter(Files.exists(_)).map(p -> _))

  /** The tenants of an installation's directory with a `modules.lock`, no `values.json`, and no project of their name under `shared/`. */
  def strayTenants(root: Path, where: Where): Vector[String] = where match
    case Where.Directory(dir) =>
      val tenants = dir.resolve("tenants")
      val shared  = sharedTenants(root, where).map(_._1).toSet
      if !Files.isDirectory(tenants) then Vector.empty
      else
        Files.list(tenants).iterator().asScala.toVector
          .filter(d => Files.exists(d.resolve(Lock.FileName)) && !Files.exists(d.resolve("values.json")))
          .map(_.getFileName.toString).filterNot(shared).sorted
    case Where.Local(_, _) => Vector.empty

  /** The local installations beside the modules: each overlay with a `settings.env`. */
  def localInstallations(root: Path): Vector[String] =
    val dir = root.resolve("installation").resolve("overlays")
    if !Files.isDirectory(dir) then Vector.empty
    else Files.list(dir).iterator().asScala.toVector.filter(d => Files.exists(d.resolve("settings.env"))).map(_.getFileName.toString).sorted

  /**
   * Validation: schema, rules, and readiness for real money (FR-010, FR-040). A manifest taking real money is
   * checked against what the control plane reports at `GET /installation` (spec 029 FR-015, FR-017), the one
   * call it makes, after the installation's settings: one marked for tests is refused first, with no call.
   * The facts read, when they were, are returned with the manifest.
   */
  def checked(args: Args, root: Path, path: Path, out: Output, controlPlane: () => ControlPlane, env: Map[String, String] = sys.env)
      : Either[Int, (Manifest, Option[Installation], Option[Readiness.Facts])] =
    checkedAt(args, root, path, out, controlPlane, env).map((m, _, i, f) => (m, i, f))

  /** `checked`, with where the installation was read. */
  def checkedAt(args: Args, root: Path, path: Path, out: Output, controlPlane: () => ControlPlane, env: Map[String, String])
      : Either[Int, (Manifest, Where, Option[Installation], Option[Readiness.Facts])] =
    Manifest.load(path) match
      case Left(problems) =>
        problems.foreach(p => out.line(s"refused $p"))
        out.line("calls: 0")
        Left(1)
      case Right(manifest) =>
        place(args, root, out, env) match
          case Left(code) => Left(code)
          case Right((where, inst)) =>
            val realMoney = manifest.realMoney || args.switches.contains("--real-money")
            var asked: Option[Readiness.Facts] = None
            val refusals =
              if !realMoney then Vector.empty
              else if manifest.projectId == "tools" then
                // spec 020: the simulator stands in for a game provider; it never runs where money is real.
                Vector(Problem("real-money", "project 'tools' holds the game provider simulator, which never runs on an installation that takes real money"))
              else inst match
                case None => Vector(Problem("real-money", "a brand taking real money needs --installation to check it against"))
                case Some(i) => Readiness.marked(inst) match
                  case Some(refusal) => Vector(Problem("real-money", refusal.stripPrefix("real-money: ")))
                  case None =>
                    val f = Readiness.reported(controlPlane())
                    asked = Some(f)
                    Readiness.refusals(Readiness.conditions(f, Some(i)))
            if refusals.nonEmpty then
              refusals.foreach(p => out.line(s"refused $p"))
              out.line(s"calls: ${asked.size}")
              Left(1)
            else Right((manifest, where, inst, asked))

  private def validate(args: Args, root: Path, path: Path, out: Output, controlPlane: () => ControlPlane, env: Map[String, String]): Int =
    checked(args, root, path, out, controlPlane, env) match
      case Left(code) => code
      case Right((manifest, inst, asked)) =>
        out.line(s"valid ${kind(manifest)} ${manifest.projectId}: ${manifest.services.size} services, ${manifest.topics.size} topics")
        inst.foreach(i => conditionLines(asked, i).foreach(out.line))
        // Each `setting:` the manifest's services read, and what this installation gives it; an unset one is
        // left out of the service's environment, so the service refuses that provider by name.
        Render.settingUses(manifest, inst).foreach { u =>
          val state = u.value match
            case Some(_)             => "set"
            case None if inst.isEmpty => "unresolved: no --installation"
            case None                => s"unset in ${inst.get.name}: ${u.variable} left out"
          out.line(s"  setting ${u.setting} -> ${u.service}.${u.variable}: $state")
        }
        out.line(s"calls: ${asked.size}")
        0

  private def kind(m: Manifest) = m match
    case _: BrandManifest  => "brand"
    case _: SharedManifest => "shared project"

  /** The brands the installation's manifests name, for a shared project's per-brand grants. */
  def brandSlugs(root: Path): Vector[String] =
    val dir = root.resolve("brands")
    if !Files.isDirectory(dir) then Vector.empty
    else
      Files.list(dir).iterator().asScala.toVector
        .filter(d => Files.exists(d.resolve("values.json")))
        .map(_.getFileName.toString)
        .sorted

  /**
   * The shared project's lock on an installation's directory (spec 029 FR-014, research R3): required there, one
   * version, checked before any call; none beside the modules. Every refusal printed.
   */
  def sharedLock(args: Args, root: Path, where: Where, inst: Option[Installation], project: String, out: Output,
      env: Map[String, String], beside: Set[String]): Either[Int, Option[(Lock, Lock.Version)]] =
    (where.lock(project), inst) match
      case (None, _) | (_, None) => Right(None)
      case (Some(path), Some(i)) =>
        def refuse(rs: Vector[String]) = { rs.foreach(r => out.line(s"refused ${shown(root, path)}: $r")); out.line("calls: 0"); 1 }
        if !Files.exists(path) then
          out.line(s"refused no version lock for '$project' in $path: a shared project on an installation's directory runs at its lock's version")
          out.line("calls: 0"); Left(1)
        else
          for
            lock    <- Lock.load(path).left.map(refuse)
            version <- Lock.checkShared(lock, i, env, Lock.GitReleases(root), beside).left.map(refuse)
          yield Some(lock -> version)

  /** A shared manifest with every service's image at `version`: the tag after the image's name replaced. */
  def retagged(manifest: SharedManifest, version: Lock.Version): SharedManifest =
    manifest.copy(services = manifest.services.map { s =>
      val at = s.image.lastIndexOf(':')
      s.copy(image = (if at > s.image.lastIndexOf('/') then s.image.substring(0, at) else s.image) + s":${version.text}")
    })

  /** The brands a shared project grants to: an installation's directory's tenants, else the repository's brands. */
  def brandsOf(root: Path, where: Where): Vector[String] = where match
    case Where.Directory(_) => where.tenants
    case Where.Local(_, _)  => brandSlugs(root)

  /**
   * `apply shared/<project>/manifest.json`: spec 001's apply, for the shared projects; a brand is applied from its
   * values. On an installation's directory (spec 029 FR-014, FR-021): at the version its lock names, its settings'
   * references resolved, in the settings' organisation, granting to the directory's brands.
   */
  private def apply(args: Args, root: Path, path: Path, out: Output, controlPlane: () => ControlPlane, env: Map[String, String]): Int =
    if !args.flags.contains("--installation") && !args.flags.contains(Where.DirectoryFlag) && !env.contains(Where.DirectoryEnv) then
      out.err("apply needs --installation <name> or --installation-dir <dir>: the settings the manifest is checked and rendered against")
      return 2
    checkedAt(args, root, path, out, controlPlane, env) match
      case Left(code) => code
      case Right((_: BrandManifest, _, _, _)) =>
        out.line(s"refused ${root.relativize(path)}: a brand is applied from its values: apply <slug> --installation <name> [--modules a,b]")
        out.line("calls: 0"); 1
      case Right((shared: SharedManifest, where, named, _)) =>
        sharedLock(args, root, where, named, shared.projectId, out, env, decided(args)) match
          case Left(code) => code
          case Right(lock) =>
            val manifest = lock.fold(shared)((_, v) => retagged(shared, v))
            // the sign-in address a shared manifest names as a setting must be set (spec 029 FR-014)
            val issuer = Option.when(Render.issuerBase(manifest.issuerBase, named).isEmpty)(
              s"refused ${shown(root, path)}: keycloak.issuerBase: ${manifest.issuerBase} is not set in ${named.fold("no installation")(i => shown(root, i.source).toString)}")
            if issuer.nonEmpty then
              issuer.foreach(out.line); out.line("calls: 0"); 1
            else
              val cp = controlPlane()
              // the topics' retention as the installation reports it (spec 029 FR-015)
              val inst = named.map(_.withReport(Readiness.reported(cp)))
              val plan = Render.plan(manifest, inst, brandsOf(root, where))
              val secrets = args.flags.get("--secrets").map(f => SecretsFile.load(root.resolve(f))).getOrElse(Right(Map.empty))
              // `checked` loaded the installation, which `apply` requires.
              val runtimes = inst.fold(Vector.empty[String])(i => Runtimes.refusal(i, Runtimes.platform(Some(cp)),
                plan.descriptors.flatMap(d => d.service.runtime.map(s"${manifest.projectId}/${d.name}" -> _))))
              secrets match
                case Left(problem) => out.err(problem); 2
                case Right(_) if runtimes.nonEmpty =>
                  runtimes.foreach(out.line); out.line("calls: 0"); 1
                case Right(values) =>
                  lock.foreach((l, _) => out.line(lockLine(root, l)))
                  val organization = inst.flatMap(where.project(manifest.projectId, _)).map(_._1)
                    .getOrElse(args.flags.get("--organization").orElse(env.get("ANKKA_ORGANIZATION")).getOrElse("eitheror"))
                  val result = Apply.run(plan, cp, Apply.Options(organization, values))
                  result.changes.foreach(c => out.line(s"changed $c"))
                  result.notes.foreach(n => out.line(s"note $n"))
                  out.line(s"changes: ${result.changes.size}")
                  result.failure match
                    case Some(f) => out.line(s"failed $f"); 1
                    case None    => 0

  /** `status shared/<project>` or `status <manifest>.json`: spec 001's status, for the shared projects and its fixtures. */
  private def status(args: Args, root: Path, which: String, out: Output, controlPlane: () => ControlPlane, realms: Option[RealmAdmin],
      env: Map[String, String]): Int =
    val candidates =
      if which.endsWith(".json") then Vector(root.resolve(which))
      else Vector(root.resolve("shared").resolve(which).resolve("manifest.json"))
    candidates.find(Files.exists(_)) match
      case None => out.err(s"no values for '$which' under brands/ and no manifest under shared/"); 2
      case Some(path) =>
        Manifest.load(path) match
          case Left(problems) => problems.foreach(p => out.line(s"refused $p")); 1
          case Right(manifest) =>
            place(args, root, out, env) match
              case Left(code) => code
              case Right((where, inst)) =>
                val lock = manifest match
                  case shared: SharedManifest => sharedLock(args, root, where, inst, shared.projectId, out, env, Set.empty)
                  case _                      => Right(None)
                lock match
                  case Left(code) => code
                  case Right(lock) =>
                    val pinned = (manifest, lock) match
                      case (shared: SharedManifest, Some((_, v))) => retagged(shared, v)
                      case _                                      => manifest
                    val cp   = controlPlane()
                    val facts = BrandCommands.facts(inst, cp)
                    val plan = Render.plan(pinned, inst.map(i => facts.fold(i)(i.withReport)), brandsOf(root, where))
                    Status.lines(plan, cp, inst.map(i => Readiness.conditions(facts.get, Some(i))), realms).foreach(out.line)
                    // spec 029 FR-010: each service against the lock's version, refused on any difference
                    lock.fold(0) { (l, v) =>
                      out.line(lockLine(root, l))
                      val differences = LockStatus.shared(v, pinned.services.map(_.name), cp.services(pinned.projectId).map(s => s.name -> s.image).toMap)
                      differences.foreach(out.line)
                      if differences.isEmpty then 0 else 1
                    }

/** Where the tool writes; the tests collect it. */
trait Output:
  def line(text: String): Unit
  def err(text: String): Unit

object Output:
  val console: Output = new Output:
    def line(text: String) = println(text)
    def err(text: String)  = System.err.println(text)

  final class Collected extends Output:
    val lines  = scala.collection.mutable.ArrayBuffer.empty[String]
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]
    def line(text: String) = lines += text
    def err(text: String)  = errors += text

/** `--secrets <file>`: `<secret>/<KEY>=<value>` lines, kept outside the repository. */
object SecretsFile:
  def load(path: Path): Either[String, Map[String, Map[String, String]]] =
    if !Files.exists(path) then Left(s"no secrets file $path")
    else
      val entries = Files.readAllLines(path).asScala.toVector.map(_.trim).filterNot(l => l.isEmpty || l.startsWith("#"))
      val parsed = entries.map { line =>
        line.split("=", 2) match
          case Array(k, v) if k.contains('/') =>
            val Array(secret, key) = k.split("/", 2): @unchecked
            Right((secret, key, v))
          case _ => Left(s"secrets file: '${line.takeWhile(_ != '=')}' is not <secret>/<KEY>=<value>")
      }
      parsed.collectFirst { case Left(e) => e } match
        case Some(e) => Left(e)
        case None =>
          Right(parsed.collect { case Right(t) => t }.groupBy(_._1).view.mapValues(_.map(t => t._2 -> t._3).toMap).toMap)

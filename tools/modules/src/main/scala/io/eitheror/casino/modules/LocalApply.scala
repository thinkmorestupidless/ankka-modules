package io.eitheror.casino.modules

import com.thinkmorestupidless.ankka.controlplane.api.ServiceLifecycle

import scala.collection.mutable

/**
 * `apply <slug>` in local mode (contracts/modules-tool.md, "Local mode"): the tool plays the vendor's
 * agent on an installation with no vendor, in the agent's order (ankka-vendor 004 `contracts/agent.md`):
 * the project, the brand's values into `tenant-values` (as `values push` would), then per module, core
 * first and each after its dependencies: the keys checked against `tenant-values`, topics with their
 * schemas, services in manifest order and waited for, then grants, made here since locally the tool is
 * the project's owner; then hostnames and the realm. A module whose key is missing is held, naming the
 * key, and so is every module after it that depends on it.
 */
object LocalApply:

  final case class Options(
      organization: String,
      realm: Option[(RealmAdmin, () => String)] = None,
      operatorsRealm: () => Option[String] = () => None,
      /** Waits for one service to settle; the tests' control plane is Ready at once. */
      ready: (ControlPlane, String, String) => Either[String, Waited] = LocalApply.poll(),
      /** Services applied only because of `--allow-unbuilt`: they have no image of this tree, so none is waited for. */
      unwaited: Set[String] = Set.empty,
      /** spec 030 D3: the brand's backoffice address and its client's secret, when the brand has one. */
      backoffice: Option[(String, Option[String])] = None,
      /**
       * spec 029 R7: called with the control plane, the project and the module before any of its services is written
       * (core with no `players` running: once its services are Ready, or not waited for): its `recorded …` line,
       * `failed recording …`, which stops the apply there, or nothing for a module the lock does not change.
       */
      record: (ControlPlane, String, String) => Option[Either[String, String]] = (_, _, _) => None
  )

  /** How a wait that did not fail ended: the service Ready, or paused by someone, which no wait outlasts. */
  enum Waited:
    case Ready, Paused

  /**
   * `GET /services/{p}/{name}` every `every` until the service is Ready or Paused, up to `within`. A Failed
   * service ends the wait at once; either failure names the service. A paused one is not waited out
   * (dev-kind, 2026-10-28: the apply waited on paused services until the control plane's token lapsed).
   */
  def poll(every: java.time.Duration = java.time.Duration.ofSeconds(5), within: java.time.Duration = java.time.Duration.ofMinutes(10))
      : (ControlPlane, String, String) => Either[String, Waited] =
    (cp, project, name) =>
      val deadline = System.nanoTime() + within.toNanos
      def lifecycle = cp.services(project).find(_.name == name).map(_.lifecycle)
      val settled   = Set(ServiceLifecycle.Ready, ServiceLifecycle.Paused, ServiceLifecycle.Failed)
      var now = lifecycle
      while !now.exists(settled) && System.nanoTime() < deadline do
        Thread.sleep(every.toMillis)
        now = lifecycle
      now match
        case Some(ServiceLifecycle.Ready)  => Right(Waited.Ready)
        case Some(ServiceLifecycle.Paused) => Right(Waited.Paused)
        case Some(ServiceLifecycle.Failed) => Left(s"service $name Failed")
        case _                             => Left(s"service $name not Ready within ${within.toMinutes}m")

  /** The installation is local: its overlay names no vendor and `ANKKA_VENDOR_URL` is unset. Else the refusal. */
  def local(installation: Installation, env: Map[String, String]): Either[String, Unit] =
    installation.get("VENDOR_URL").orElse(env.get("ANKKA_VENDOR_URL")) match
      case Some(url) => Left(s"installation ${installation.name} has a vendor ($url): its agent applies modules; use values push and the vendor's entitlements")
      case None      => Right(())

  /**
   * The plan's services `contract/keys.md` lists as not yet built, each with its module: the release's
   * `CASINO_RELEASE_REQUIRE_BUILDS` refusal (contracts/release.md), made by default here. Such a service has no
   * image of its own tree, so on kind it pulls nothing, or runs one built on another branch whose topic
   * schemas need not match the ones this tree declares (dev-kind, 2026-10-28: kyc and payouts in
   * ImagePullBackOff, players and attribution refusing to start their projections).
   */
  def unbuilt(plan: BrandPlan, keys: Keys): Vector[(String, String)] =
    plan.inOrder.flatMap(m => m.services.map(_.name).filter(keys.notYetBuilt.contains).map(m.name -> _))

  /**
   * The modules with a service running in the project (`running`, by name) that `lock` does not name, in the
   * manifests' order (spec 029 FR-009, research R5): applying from the lock reports each and removes none.
   */
  def unlocked(lock: Lock, manifests: Vector[ModuleManifest], running: Set[String]): Vector[String] =
    manifests.filterNot(m => lock.modules.contains(m.name)).filter(_.services.exists(s => running.contains(s.name))).map(_.name)

  def run(plan: BrandPlan, values: Values, installation: Option[Installation], cp: ControlPlane, options: Options): ApplyResult =
    val changes = mutable.ArrayBuffer.empty[String]
    val notes   = mutable.ArrayBuffer.empty[String]
    val records = mutable.ArrayBuffer.empty[String]
    // a failed record stops the apply there: no later module, no hostnames, no realm; its line says why
    var unrecorded = false
    def step[A](name: String)(body: => A): Either[String, A] =
      try Right(body)
      catch case e: ControlPlaneError => Left(s"$name: ${e.message}")

    val project = plan.project
    val result = for
      _ <- step("project") {
        if cp.project(project).isEmpty then
          cp.createProject(project, values.name, options.organization)
          changes += s"project $project created"
      }
      present <- step("values") {
        val entries = Values.all(values, project, installation)
        // Entries are added or replaced and every other entry kept (control plane reference), so the secret keys `secrets` set survive.
        cp.setSecret(project, BrandRender.TenantValues, entries)
        notes += s"values ${BrandRender.TenantValues} written (${entries.size} values)"
        cp.secrets(project).find(_.name == BrandRender.TenantValues).map(_.entries.toSet).getOrElse(Set.empty)
      }
      _ <- {
        val held = mutable.ArrayBuffer.empty[String]
        plan.inOrder.foldLeft[Either[String, Unit]](Right(())) { (acc, m) =>
          acc.flatMap { _ =>
            val missing = m.configuration.filterNot(present)
            val waiting = m.dependencies.filter(held.contains)
            if unrecorded then Right(())
            else if missing.nonEmpty || waiting.nonEmpty then
              held += m.name
              notes += s"module ${m.name} held: ${if missing.nonEmpty then s"missing ${missing.mkString(", ")}: set it with values push or secrets" else s"its dependency ${waiting.mkString(", ")} is held"}"
              Right(())
            else
              // spec 029 R7: recorded before it is applied; core with no players running has nowhere to be recorded
              // until its services are Ready. A failed record stops everything after it; what is written stays written.
              def recorded(): Boolean =
                options.record(cp, project, m.name).foreach { r =>
                  records += r.merge
                  unrecorded = r.isLeft
                }
                !unrecorded
              if m.name == Core && ModuleRecorder.playersAt(cp, project).isLeft then
                module(project, m, cp, options, changes, notes).map(_ => recorded())
              else if recorded() then module(project, m, cp, options, changes, notes)
              else Right(())
          }
        }
      }
      _ <- if unrecorded then Right(()) else step("hostnames")(BrandCommands.addHostnames(values, project, cp, new Output:
        def line(text: String) = if text.startsWith("changed ") then changes += text.stripPrefix("changed ") else notes += text.stripPrefix("note ")
        def err(text: String)  = notes += text
      ))
      _ <- if unrecorded then Right(()) else step("realm") {
        options.realm match
          case Some((admin, json)) => changes ++= Realm.ensure(admin, values.slug, json(), options.operatorsRealm(), options.backoffice)
          case None => notes += s"realm casino-${values.slug} not checked: no Keycloak administrator (CASINO_KEYCLOAK_ADMIN_USERNAME, _PASSWORD)"
      }
    yield ()
    ApplyResult(changes.toVector, notes.toVector, result.left.toOption, records.toVector)

  /** The module that brings the brand's `players` (spec 029 R7): on a fresh project nothing can be recorded before it is Ready. */
  private val Core = "core"

  /** One module: topics, its services in order each waited for, exposure, grants (spec 001's diffing, per module). */
  private def module(project: String, m: ModulePlan, cp: ControlPlane, options: Options, changes: mutable.ArrayBuffer[String], notes: mutable.ArrayBuffer[String]): Either[String, Unit] =
    val legacy = Plan(project, project, m.topics, m.services, m.exposed, Vector.empty, m.grantsMade, m.grantsReceived, None)
    val r = Apply.run(legacy, cp, Apply.Options(options.organization))
    changes ++= r.changes.filterNot(_.startsWith("project "))
    notes ++= r.notes
    r.failure.map(f => s"module ${m.name}: $f").toLeft(()).flatMap { _ =>
      m.services.foldLeft[Either[String, Unit]](Right(())) { (acc, d) =>
        acc.flatMap { _ =>
          if options.unwaited.contains(d.name) then
            notes += s"service ${d.name} not waited for: applied without a build (--allow-unbuilt)"
            Right(())
          else
            options.ready(cp, project, d.name).left.map(e => s"module ${m.name}: $e").map {
              case Waited.Paused => notes += s"service ${d.name} is paused: not waited for"
              case Waited.Ready  => ()
            }
        }
      }
    }

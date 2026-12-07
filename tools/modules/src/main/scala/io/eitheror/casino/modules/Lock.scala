package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.{JsonSchema, JsonSchemaFactory, SpecVersion}

import java.nio.file.{Files, Path}
import scala.collection.immutable.ListMap
import scala.jdk.CollectionConverters.*
import scala.util.Try

/**
 * A tenant's version lock, `<dir>/tenants/<name>/modules.lock` (spec 029 FR-007, research R2): for a brand,
 * each module it runs at one version, core among them; for a shared project, the one version its services
 * run at. A version is a release, read from the repository's tag `v<version>` (research R3), or, on an
 * installation marked for tests, a build of a test run (FR-019).
 */
final case class Lock(path: Path, entries: Lock.Entries):

  /** The modules a brand's lock names, in its order; none for a shared project's. */
  def modules: ListMap[String, Lock.Version] = entries match
    case Lock.Entries.Brand(modules) => modules
    case Lock.Entries.Shared(_)      => ListMap.empty

  /** What the lock says, as the `lock …` line prints it: `core 0.4.0, casino 0.4.0`, or `version 0.3.0`. */
  def summary: String = entries match
    case Lock.Entries.Brand(modules)  => modules.map((m, v) => s"$m ${v.text}").mkString(", ")
    case Lock.Entries.Shared(version) => s"version ${version.text}"

object Lock:

  val FileName = "modules.lock"

  enum Version:
    /** `<major>.<minor>.<patch>`: a tag `v<semver>` of this repository must exist. */
    case Release(semver: String)
    /** `0.0.0-t<run>-<attempt>`: a test run's build, admitted only on an installation marked for tests. */
    case Build(run: Long, attempt: Int)

    def text: String = this match
      case Release(semver)     => semver
      case Build(run, attempt) => s"0.0.0-t$run-$attempt"

  object Version:
    private val ReleaseForm = "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)".r
    private val BuildForm   = "0\\.0\\.0-t([0-9]+)-([0-9]+)".r

    def parse(text: String): Option[Version] = text match
      case ReleaseForm(_, _, _)  => Some(Release(text))
      case BuildForm(run, again) => for r <- run.toLongOption; a <- again.toIntOption yield Build(r, a)
      case _                     => None

  enum Entries:
    case Brand(modules: ListMap[String, Version])
    case Shared(version: Version)

  // ── the schema ─────────────────────────────────────────────────────────────

  private val mapper  = ObjectMapper()
  private val factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)

  private lazy val document: ObjectNode =
    val in = getClass.getResourceAsStream("/modules-lock.v1.json")
    try mapper.readTree(in).asInstanceOf[ObjectNode] finally in.close()

  /** The contract's schema as it is (contracts/lock.schema.json). */
  private lazy val contract: JsonSchema = factory.getSchema(document)

  /**
   * One form of the schema on its own (0 a brand's, 1 a shared project's), so a refusal names the entry and
   * not both forms. A brand's leaves `core` to `check`, which refuses its absence in research R4's order.
   */
  private def form(i: Int): JsonSchema =
    val doc = mapper.createObjectNode()
    doc.set("$schema", document.get("$schema"))
    doc.set("$defs", document.get("$defs"))
    document.get("oneOf").get(i).properties().asScala.foreach(e => doc.set(e.getKey, e.getValue.deepCopy()))
    if i == 0 then doc.path("properties").path("modules").asInstanceOf[ObjectNode].remove("required")
    factory.getSchema(doc)

  private lazy val brandForm  = form(0)
  private lazy val sharedForm = form(1)

  /** What the contract's schema says of a document: nothing when it is a lock. */
  def bySchema(node: JsonNode): Vector[String] = contract.validate(node).asScala.toVector.map(_.getMessage)

  /** A lock read from its file, or why it is not one, each naming the entry. Nothing is called. */
  def load(path: Path): Either[Vector[String], Lock] =
    Try(Files.readString(path)).toEither.left.map(e => Vector(s"cannot be read: ${e.getMessage}")).flatMap(parse(path, _))

  def parse(path: Path, text: String): Either[Vector[String], Lock] =
    Try(mapper.readTree(text)).toEither.left.map(e => Vector(s"a version lock is not JSON: ${e.getMessage.linesIterator.next()}")).flatMap {
      case node: ObjectNode =>
        val schema = if node.has("modules") then brandForm else sharedForm
        def notVersion(at: String, text: String) = s"$at: '$text' is not a version: <major>.<minor>.<patch>, or a build 0.0.0-t<run>-<attempt>"
        val messages = schema.validate(node).asScala.toVector.map { m =>
          val at = m.getInstanceLocation.toString.stripPrefix("$").stripPrefix(".")
          if m.getType == "pattern" then notVersion(at, m.getInstanceNode.asText())
          else if at.isEmpty then m.getMessage.stripPrefix("$: ")
          else s"$at: ${m.getMessage.stripPrefix(s"${m.getInstanceLocation}: ")}"
        }.distinct
        // the schema's build form admits a run or an attempt too long to hold: refused as the schema's form is
        def version(at: String, text: String): Either[String, Version] = Version.parse(text).toRight(notVersion(at, text))
        if messages.nonEmpty then Left(messages)
        else if node.has("modules") then
          val read = node.get("modules").properties().iterator().asScala.toVector.map(e => e.getKey -> version(s"modules.${e.getKey}", e.getValue.asText()))
          val refused = read.collect { case (_, Left(r)) => r }
          if refused.nonEmpty then Left(refused)
          else Right(Lock(path, Entries.Brand(ListMap.from(read.collect { case (m, Right(v)) => m -> v }))))
        else version("version", node.get("version").asText()).left.map(Vector(_)).map(v => Lock(path, Entries.Shared(v)))
      case _ => Left(Vector("a version lock is a JSON object"))
    }

  // ── the releases: the repository's tags (research R3) ──────────────────────

  enum Missing:
    /** No tag `v<version>`: the version is not a release. */
    case NoTag
    /** The release does not hold the module. */
    case NoModule
    /** Git failed otherwise; its words. */
    case Failed(reason: String)

  /** Where a release's manifests are read. */
  trait Releases:
    /** `modules/<module>/module.json` as the release `version` holds it. */
    def manifest(module: String, version: String): Either[Missing, String]
    /** Whether `version` is a release. */
    def exists(version: String): Boolean

  /**
   * The repository's git tags, asked for as `refs/tags/v<version>` so a branch of that name is never read as a
   * release (research, T002): `git -C <root> show refs/tags/v<version>:modules/<module>/module.json`.
   */
  final class GitReleases(root: Path, scratch: () => Path = () => Files.createTempFile("casino-git-", ".err"),
      stdout: java.io.InputStream => String = in => String(in.readAllBytes())) extends Releases:
    /**
     * One git command: its exit, stdout and stderr. Git speaks English here (`LC_ALL=C`), since its refusals are
     * read by their words; stderr goes to a file, so neither stream fills while the other is read; and the
     * command is bounded, killed after [[GitReleases.Within]]. Git not run, or its output not read, is an answer
     * with its reason, so the caller refuses naming the tag, never a stack trace.
     */
    private def git(args: String*): (Int, String, String) =
      var errors: Option[Path] = None
      try
        errors = Some(scratch())
        val pb = ProcessBuilder((Seq("git", "-C", root.toString) ++ args).asJava).redirectError(errors.get.toFile)
        pb.environment().put("LC_ALL", "C")
        val p   = pb.start()
        val out = java.util.concurrent.CompletableFuture.supplyAsync(() => stdout(p.getInputStream))
        if !p.waitFor(GitReleases.Within.toSeconds, java.util.concurrent.TimeUnit.SECONDS) then
          p.destroyForcibly()
          (-1, "", s"git ${args.headOption.getOrElse("")} did not finish within ${GitReleases.Within.toSeconds}s")
        else (p.exitValue(), out.get(), Files.readString(errors.get))
      catch
        case e: java.io.IOException => (-1, "", s"git cannot be run: ${e.getMessage}")
        case e: java.util.concurrent.ExecutionException =>
          (-1, "", s"git's output could not be read: ${Option(e.getCause).fold(e.getMessage)(_.getMessage)}")
      finally errors.foreach(Files.deleteIfExists(_))

    def manifest(module: String, version: String): Either[Missing, String] =
      git("show", s"refs/tags/v$version:modules/$module/module.json") match
        case (0, text, _)                               => Right(text)
        case (_, _, err) if err.contains("invalid object name") => Left(Missing.NoTag)
        case (_, _, err) if err.contains("does not exist in")   => Left(Missing.NoModule)
        case (_, _, err) if err.contains("unknown revision")    => Left(Missing.NoTag)
        case (code, _, err)                             => Left(Missing.Failed(s"git show refs/tags/v$version: exit $code: ${err.trim}"))

    def exists(version: String): Boolean = git("rev-parse", "--verify", "--quiet", s"refs/tags/v$version")._1 == 0

  object GitReleases:
    /** The longest one git command is waited for. */
    val Within: java.time.Duration = java.time.Duration.ofSeconds(30)

  // ── a dependency's range (research R4) ─────────────────────────────────────

  object Range:
    private val Bound = "(>=|<=|>|<)([0-9]+)\\.([0-9]+)\\.([0-9]+)".r

    private def semver(v: String): Option[(Int, Int, Int)] = v.split('.') match
      case Array(a, b, c) => for x <- a.toIntOption; y <- b.toIntOption; z <- c.toIntOption yield (x, y, z)
      case _              => None

    private given Ordering[(Int, Int, Int)] = Ordering.Tuple3[Int, Int, Int]

    /** Whether `version` is within `range`, space-separated `>=`, `>`, `<=`, `<` bounds; a range of another form is not read. */
    def admits(range: String, version: String): Either[String, Boolean] =
      val ord    = summon[Ordering[(Int, Int, Int)]]
      val bounds = range.trim.split("\\s+").toVector.filter(_.nonEmpty)
      semver(version).toRight(s"'$version' is not <major>.<minor>.<patch>").flatMap { v =>
        bounds.foldLeft[Either[String, Boolean]](Right(true)) { (acc, b) =>
          acc.flatMap { held =>
            b match
              case Bound(op, x, y, z) =>
                val c = ord.compare(v, (x.toInt, y.toInt, z.toInt))
                Right(held && (op match
                  case ">=" => c >= 0
                  case ">"  => c > 0
                  case "<=" => c <= 0
                  case _    => c < 0))
              case other => Left(s"range '$range': '$other' is not one of >=, >, <=, < and a version")
          }
        }
      }

  // ── the checks (research R4) ───────────────────────────────────────────────

  /** The arguments a lock decides instead (FR-008). */
  val Decided: Vector[String] = Vector("--modules", "--version", "--channel")

  private val DecidedRefusal = "a version lock decides the versions; --version, --channel and --modules are not taken beside it"

  private def buildRefusal(at: String, v: Version) =
    s"$at: '${v.text}' is a build; only an installation marked for tests (TEST_INSTALLATION) runs builds"

  private def vendor(installation: Installation, env: Map[String, String]): Option[String] =
    installation.get("VENDOR_URL").orElse(env.get("ANKKA_VENDOR_URL").map(_.trim).filter(_.nonEmpty))
      .map(url => s"installation ${installation.name} has a vendor ($url): the entitlement decides versions there")

  /**
   * One module's manifest at its locked version: a release's from its tag, rendered as the release published
   * it (images at the version, topics' contracts inlined); a build's from the working tree, its images at the
   * build. A refusal of the module's manifest is the `Left`'s second element, its kind the first (0 unknown, 1 not a release).
   */
  private def manifestAt(module: String, version: Version, tree: Vector[ModuleManifest], releases: Releases): Either[(Int, String), ModuleManifest] =
    val at = s"modules.$module"
    val unknown = (0, s"$at: no manifest describes module '$module'")
    def rendered(m: ModuleManifest): Either[(Int, String), ModuleManifest] =
      ReleaseRender.render(m, version.text)
        .flatMap(doc => ModuleManifest.parse(mapper.writeValueAsString(doc)))
        .left.map(rs => (0, s"$at: ${version.text}: ${rs.mkString("; ")}"))
    version match
      case Version.Build(_, _) => tree.find(_.name == module).toRight(unknown).flatMap(rendered)
      case Version.Release(v) =>
        releases.manifest(module, v) match
          case Right(text) => ModuleManifest.parse(text).left.map(rs => (0, s"$at: $v: ${rs.mkString("; ")}")).flatMap(rendered)
          case Left(Missing.NoModule) => Left(unknown)
          case Left(Missing.NoTag) =>
            if tree.exists(_.name == module) then Left((1, s"$at: '$v' is not a release (no tag v$v)")) else Left(unknown)
          case Left(Missing.Failed(reason)) => Left((1, s"$at: $reason"))

  /**
   * A brand's lock against the manifests it names, refused before any call, every refusal in research R4's
   * order: a module no manifest describes; a version that is not a release, or a build off an installation
   * marked for tests; `core` absent; a dependency the lock leaves out; a version outside a dependency's range;
   * `--modules`, `--version` or `--channel` beside it (`beside`); and a vendor serving the installation (FR-013).
   * Admitted, the lock's manifests at their versions, in the lock's order.
   *
   * A dependency locked at a build is not compared with a range: a build carries the working tree's manifests,
   * and its version, `0.0.0-t…`, says nothing of where it falls among the releases.
   */
  def check(lock: Lock, tree: Vector[ModuleManifest], installation: Installation, env: Map[String, String], releases: Releases,
      beside: Set[String]): Either[Vector[String], Vector[ModuleManifest]] =
    lock.entries match
      case Entries.Shared(_) =>
        Left(Vector("a brand's lock names its modules ({\"modules\": {…}}), core among them, not one version") ++
          Option.when(Decided.exists(beside))(DecidedRefusal) ++ vendor(installation, env))
      case Entries.Brand(modules) =>
        val read = modules.toVector.map { (m, v) =>
          val build = v match
            case Version.Build(_, _) if !installation.testMarked => Some(buildRefusal(s"modules.$m", v))
            case _                                               => None
          m -> manifestAt(m, v, tree, releases).flatMap(manifest => build.map(r => (1, r)).toLeft(manifest))
        }
        val unknown    = read.collect { case (_, Left((0, r))) => r }
        val notRelease = read.collect { case (_, Left((1, r))) => r }
        val admitted   = read.collect { case (_, Right(m)) => m }
        val core       = Option.unless(modules.contains("core"))("modules: core is required")
        // core's absence is refused once, above, not again for each module that depends on it
        val absent = admitted.flatMap(m => m.dependencies.filterNot(d => modules.contains(d.module) || d.module == "core")
          .map(d => s"modules.${m.name}: depends on ${d.module}, which the lock does not name"))
        val ranges = admitted.flatMap { m =>
          m.dependencies.flatMap { d =>
            modules.get(d.module).collect { case Version.Release(w) => w }.flatMap { w =>
              Range.admits(d.range, w) match
                case Right(true)    => None
                case Right(false)   => Some(s"modules.${m.name}: ${m.name} ${modules(m.name).text} needs ${d.module} ${d.range}; the lock names ${d.module} $w")
                case Left(problem)  => Some(s"modules.${m.name}: $problem")
            }
          }
        }
        val refusals = unknown ++ notRelease ++ core ++ absent ++ ranges ++
          Option.when(Decided.exists(beside))(DecidedRefusal) ++ vendor(installation, env)
        if refusals.nonEmpty then Left(refusals) else Right(admitted)

  /**
   * A shared project's lock (FR-014): one release, or a build on an installation marked for tests; the shared
   * manifest itself is always the working tree's (research R3). Refused as a brand's is, before any call.
   */
  def checkShared(lock: Lock, installation: Installation, env: Map[String, String], releases: Releases,
      beside: Set[String] = Set.empty): Either[Vector[String], Version] =
    val version = lock.entries match
      case Entries.Brand(_) => Left("a shared project's lock names one version ({\"version\": …}), not modules")
      case Entries.Shared(v @ Version.Release(semver)) =>
        if releases.exists(semver) then Right(v) else Left(s"version: '$semver' is not a release (no tag v$semver)")
      case Entries.Shared(v @ Version.Build(_, _)) =>
        if installation.testMarked then Right(v) else Left(buildRefusal("version", v))
    val refusals = version.left.toOption.toVector ++ Option.when(Decided.exists(beside))(DecidedRefusal) ++ vendor(installation, env)
    if refusals.nonEmpty then Left(refusals) else version.left.map(Vector(_))

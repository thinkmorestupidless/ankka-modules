package io.eitheror.casino.modules

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * Where an installation's settings, a tenant's values and its version lock are read (spec 029 FR-005,
 * research R1): a local installation beside the modules (`installation/overlays/<name>/`, `brands/<slug>/`),
 * or an installation's directory outside this repository (`<dir>/casino/`, `<dir>/tenants/<name>/`).
 * Module manifests, shared manifests, schemas, the contract and the realm templates are always the
 * repository's, whichever this is.
 */
enum Where:
  /** Beside the modules; `name` is the overlay `--installation` names, when it names one. */
  case Local(root: Path, name: Option[String])
  /** An installation's directory. */
  case Directory(dir: Path)

  /** The installation's settings; none when a local installation is not named. */
  def settings: Option[Path] = this match
    case Local(root, name) => name.map(n => root.resolve("installation").resolve("overlays").resolve(n).resolve("settings.env"))
    case Directory(dir)    => Some(dir.resolve("casino").resolve("settings.env"))

  /** Where a brand's values are kept. */
  def values(slug: String): Path = this match
    case Local(root, _) => root.resolve("brands").resolve(slug).resolve("values.json")
    case Directory(dir) => dir.resolve("tenants").resolve(slug).resolve("values.json")

  /** Where a tenant's version lock is kept: none beside the modules. */
  def lock(tenant: String): Option[Path] = this match
    case Local(_, _)    => None
    case Directory(dir) => Some(dir.resolve("tenants").resolve(tenant).resolve("modules.lock"))

  /** The brands this place holds values for, by slug. */
  def tenants: Vector[String] =
    val under = this match
      case Local(root, _) => root.resolve("brands")
      case Directory(dir) => dir.resolve("tenants")
    if !Files.isDirectory(under) then Vector.empty
    else Files.list(under).iterator().asScala.toVector.filter(d => Files.exists(d.resolve("values.json"))).map(_.getFileName.toString).sorted

  /**
   * On an installation's directory, the organisation a tenant's project is made in and the project: the
   * settings' `ORGANIZATION` and the tenant's name (FR-021, research R12). Beside the modules, none: the
   * tool behaves as before (the slug, in `--organization`, `ANKKA_ORGANIZATION` or `eitheror`).
   */
  def project(tenant: String, installation: Installation): Option[(String, String)] = this match
    case Local(_, _)  => None
    case Directory(_) => installation.organization.map(_ -> tenant)

  /** How the place is named in a refusal. */
  def describe: String = this match
    case Local(_, Some(n)) => s"installation/overlays/$n"
    case Local(_, None)    => "brands/"
    case Directory(dir)    => dir.toString

object Where:

  val DirectoryFlag = "--installation-dir"
  val DirectoryEnv  = "CASINO_INSTALLATION_DIR"

  /**
   * `--installation-dir`, else `CASINO_INSTALLATION_DIR`, else `--installation <name>` as a local installation.
   * Beside a directory, `--installation` must not name a local overlay and must equal the settings' `INSTALLATION`.
   */
  def from(args: Main.Args, env: Map[String, String], root: Path): Either[String, Where] =
    args.flags.get(DirectoryFlag).orElse(env.get(DirectoryEnv)).map(_.trim).filter(_.nonEmpty) match
      case None => Right(Local(root, args.flags.get("--installation")))
      case Some(named) =>
        val dir = root.resolve(Paths.get(named)).normalize
        val where = Directory(dir)
        val settings = where.settings.get
        args.flags.get("--installation") match
          case Some(name) if Files.isDirectory(root.resolve("installation").resolve("overlays").resolve(name)) =>
            Left(s"$name is a local installation (installation/overlays/$name) and $dir is an installation's directory: name one")
          case _ if !Files.exists(settings) => Left(s"no installation's settings: $settings does not exist")
          case Some(name) =>
            Installation.fromFile(name, settings).flatMap { i =>
              i.get("INSTALLATION") match
                case Some(`name`) => Right(where)
                case stated       => Left(s"--installation $name is not ${stated.getOrElse("named")}, which $settings names")
            }
          case None => Right(where)

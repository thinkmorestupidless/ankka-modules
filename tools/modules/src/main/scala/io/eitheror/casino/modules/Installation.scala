package io.eitheror.casino.modules

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/**
 * What an installation is configured to do: its settings, `installation/overlays/<name>/settings.env` for
 * a local installation or `<dir>/casino/settings.env` for an installation's directory (spec 029 FR-005),
 * the same file kustomize renders into the `casino-installation` ConfigMap (installation/README.md).
 */
final case class Installation(name: String, settings: Map[String, String], source: Path):
  def get(key: String): Option[String] = settings.get(key).map(_.trim).filter(_.nonEmpty)
  def flag(key: String): Option[Boolean] = get(key).map(_.equalsIgnoreCase("true"))
  def int(key: String): Option[Int] = get(key).flatMap(_.toIntOption)

  /** Marked for tests (`TEST_INSTALLATION=true`, spec 029 FR-019). */
  def testMarked: Boolean = flag("TEST_INSTALLATION").contains(true)

  /** The organisation its tenants' projects are made in (`ORGANIZATION`, spec 029 FR-021). */
  def organization: Option[String] = get("ORGANIZATION")

  /** The longest retention the installation allows: `forever` or `<n>d`. */
  def longestRetentionDays: Option[Option[Int]] =
    get("TOPIC_LONGEST_RETENTION").map(v => if v == "forever" then None else v.stripSuffix("d").toIntOption)

object Installation:
  /**
   * The installation `where` names: a local overlay by its name, none when no local installation is named,
   * and an installation's directory by the `INSTALLATION` its settings name.
   */
  def load(where: Where): Either[String, Option[Installation]] = where match
    case Where.Local(root, name) => name.fold(Right(None))(n => load(root, n).map(Some(_)))
    case d: Where.Directory =>
      val file = d.settings.get
      fromFile(d.dir.getFileName.toString, file).flatMap { i =>
        i.get("INSTALLATION") match
          case Some(name) => Right(Some(i.copy(name = name)))
          case None       => Left(s"$file: INSTALLATION: an installation's settings name the installation")
      }

  def load(root: Path, name: String): Either[String, Installation] =
    fromFile(name, root.resolve("installation").resolve("overlays").resolve(name).resolve("settings.env"))

  def fromFile(name: String, file: Path): Either[String, Installation] =
    if !Files.exists(file) then Left(s"no installation '$name': $file does not exist")
    else
      val settings = Files.readAllLines(file).asScala.toVector
        .map(_.trim)
        .filterNot(l => l.isEmpty || l.startsWith("#"))
        .flatMap { line =>
          line.split("=", 2) match
            case Array(k, v) => Some(k.trim -> v.trim)
            case _           => None
        }
        .toMap
      Right(Installation(name, settings, file))

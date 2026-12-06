package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.ObjectMapper

import scala.util.Try

/**
 * Whether the installation's platform can run the runtimes an apply names (spec 031 FR-004,
 * contracts/runtime-check.md). The rule is ankka's: a platform runs a runtime of its own major
 * version whose minor is its own or the one below; patch versions are not compared. A platform
 * whose version is not reported runs nothing, as a fact not reported is unmet (Readiness). The version is
 * the control plane's alone (spec 029 FR-020).
 */
object Runtimes:

  /** The platform's version as the control plane reported it, or that no control plane was asked (spec 029 FR-020). */
  enum Platform:
    case Asked(reported: Option[String], source: String)
    case NotAsked

    def version: Option[String] = this match
      case Asked(v, _) => v
      case NotAsked    => None

  /** What `render` and `validate` print, having asked no control plane (spec 029 FR-020, contracts/modules-tool.md). */
  val NotChecked = "note the runtimes were not checked: no control plane was asked"

  private def majorMinor(version: String): Option[(Int, Int)] =
    version.trim.stripPrefix("v").takeWhile(c => c.isDigit || c == '.').split('.') match
      case Array(major, minor, _*) => for a <- major.toIntOption; b <- minor.toIntOption yield (a, b)
      case _                       => None

  def supports(platform: String, runtime: String): Boolean =
    (majorMinor(platform), majorMinor(runtime)) match
      case (Some((pMajor, pMinor)), Some((rMajor, rMinor))) => pMajor == rMajor && (rMinor == pMinor || rMinor == pMinor - 1)
      case _                                                => false

  /** The runtimes of `named` that a platform at `platform` cannot run; every one when it is not reported. */
  def unsupported(platform: Option[String], named: Set[String]): Set[String] =
    platform.fold(named)(p => named.filterNot(supports(p, _)))

  /**
   * The platform's version: `GET /installation`'s `platformVersion` and nothing else (spec 029 FR-020; amends
   * spec 031, which fell back to the settings' `PLATFORM_VERSION`); `NotAsked` when no control plane is.
   * Read on its own, not through `Readiness.Facts`: it is not a fact of the real-money check.
   */
  def platform(cp: Option[ControlPlane]): Platform = cp match
    case None => Platform.NotAsked
    case Some(c) =>
      val reported = Try(c.installation()).toOption.flatten.flatMap { json =>
        Try(ObjectMapper().readTree(json).path("platformVersion")).toOption
          .filter(n => n.isTextual && n.asText().trim.nonEmpty).map(_.asText().trim)
      }
      Platform.Asked(reported, Readiness.Reported)

  /**
   * The refusal for the runtimes `byService` names (`module/service -> runtime`) that the installation's
   * platform cannot run, as the contract words it; empty when every one is supported.
   */
  def refusal(installation: Installation, platform: Platform, byService: Vector[(String, String)]): Vector[String] =
    val bad = platform match
      case Platform.NotAsked     => Set.empty[String] // not checked, so nothing refused (FR-020)
      case Platform.Asked(v, _)  => unsupported(v, byService.map(_._2).toSet)
    if bad.isEmpty then Vector.empty
    else
      val head = platform.version match
        case Some(v) =>
          s"refused: the installation ${installation.name} runs platform $v, which cannot run runtime ${bad.toVector.sorted.mkString(", ")}"
        case None =>
          s"refused: the installation ${installation.name} reports no platform version (from ${Readiness.Reported})"
      Vector(
        head,
        s"  (named by: ${byService.filter((_, r) => bad.contains(r)).map(_._1).mkString(", ")})",
        "  a platform runs runtimes of its own minor version and the one below"
      )

package io.eitheror.casino.contract.access

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * Spec 034 FR-011: no service route admits a caller for being in the brand's project. The compiler
 * holds most of it once `Routes.service` is gone; this holds the rest, reading every service's main
 * sources for the shapes that admit by project: ankka's project-wide matchers, the deprecated
 * recipes, and a pattern that admits a service of any name. A handler reading the caller's project
 * to scope its answer is not an admission and is not reported.
 */
object ServiceRouteScan:

  final case class Site(file: String, line: Int, text: String):
    override def toString: String = s"$file:$line: $text"

  private val shapes: Vector[(String, scala.util.matching.Regex)] = Vector(
    "a project-wide matcher"            -> """Callers\.anyInProject|Callers\.anyService|CallerMatcher\.AnyInProject""".r,
    "the project's services"            -> """Routes\.service\(""".r,
    "the project or a payments operator" -> """projectOrPaymentsOperator""".r,
    "the named class naming no one"     -> """serviceNamed\(\s*[^,()]+\)|serviceNamed\(\s*[^,()]+,\s*(Some|None)\b""".r,
    "a service of any name, admitted"   -> """Caller\.Service\(\s*[^,()]+,\s*_\s*\).*(=>\s*true|AuthDecision\.Allow)""".r
  )

  /** A line that is a comment, or the part of a line before its comment. */
  private def code(line: String): String =
    val t = line.trim
    if t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") then "" else line.split("//", 2).head

  def sites(root: Path = Paths.get(".")): Vector[Site] =
    val services = root.resolve("services")
    val files = Files.walk(services).iterator.asScala
      .filter(p => p.toString.endsWith(".scala") && p.toString.contains("/src/main/"))
      .toVector.sortBy(_.toString)
    for
      file          <- files
      (line, index) <- Files.readAllLines(file).asScala.toVector.zipWithIndex
      body           = code(line)
      if shapes.exists((_, r) => r.findFirstIn(body).nonEmpty)
    yield Site(root.relativize(file).toString, index + 1, line.trim)

class ServiceRouteScanSuite extends munit.FunSuite:

  // spec 034 FR-011: before the routes named their callers it listed the 24 sites of contracts/callers.md.
  test("no service route admits a caller for being part of the brand alone") {
    val found = ServiceRouteScan.sites()
    assert(found.isEmpty, s"${found.size} route(s) admit by project; name the callers:\n${found.mkString("\n")}")
  }

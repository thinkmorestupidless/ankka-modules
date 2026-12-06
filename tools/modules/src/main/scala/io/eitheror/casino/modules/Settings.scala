package io.eitheror.casino.modules

import java.nio.file.Path

/**
 * What an installation's settings may hold (spec 029 FR-016, research R9): the casino's own settings and
 * nothing the platform states. A line restating a platform fact, or one the platform's own overlay sets
 * and nothing here reads, is refused naming the line and where the fact is stated. Every other line is
 * accepted: the payment providers' addresses are many and grow, and an unknown line is read by nothing.
 */
object Settings:

  /** One refused line of a settings file. */
  final case class Refusal(source: Path, key: String, reason: String):
    override def toString: String = s"$source: $key: $reason"

  /**
   * The facts the control plane reports at `GET /installation` (spec 029 FR-015, FR-020), by the line that
   * restated each and the fact's name there: the eight readiness reads, and the platform's version.
   */
  val Facts: Map[String, String] = Map(
    "BACKUP_POINT_IN_TIME"             -> "backups.target",
    "BACKUP_OFF_CLUSTER_COPY_REQUIRED" -> "backups.copyRequired",
    "ERASURE_ENABLED"                  -> "erasure.enabled",
    "ERASURE_KEYRING_REPLICAS"         -> "erasure.keyringInstances",
    "BROKER_REPLICAS"                  -> "broker.nodes",
    "TOPIC_COPIES"                     -> "broker.defaultCopies",
    "BROKER_MIN_IN_SYNC"               -> "broker.minInSync",
    "TOPIC_LONGEST_RETENTION"          -> "retention.longest",
    "PLATFORM_VERSION"                 -> "platformVersion"
  )

  /** Set by the platform's own overlay and read by nothing here. */
  val Overlay: Vector[String] = Vector("CLOUD_PROVIDER", "CLOUD_ACCOUNT", "CLOUD_LOCATION", "SECRET_BACKEND", "OBJECT_STORE", "OTLP_ENDPOINT")

  /** The test mark's name before spec 029 (spec 034 FR-012). */
  val OldTestMark = "TRUST_TEST_ADDRESS"

  /**
   * Every line `installation`'s settings may not hold, in one order: the reported facts', the overlay's, then the
   * old test mark; and on an installation's directory, `ORGANIZATION` when it is missing (FR-021).
   */
  def check(installation: Installation, onDirectory: Boolean = false): Vector[Refusal] =
    val present = installation.settings.keySet
    def refused(key: String, reason: String) = Option.when(present.contains(key))(Refusal(installation.source, key, reason))
    Facts.toVector.sortBy(_._1).flatMap((key, fact) => refused(key, s"$fact is reported at ${Readiness.Reported}; settings state no platform fact")) ++
      Overlay.flatMap(refused(_, "set by the platform's own overlay and read by nothing here")) ++
      refused(OldTestMark, "renamed TEST_INSTALLATION (spec 029 FR-019)") ++
      Option.when(onDirectory && installation.organization.isEmpty)(
        Refusal(installation.source, "ORGANIZATION", "an installation's directory needs the organisation its projects are made in"))

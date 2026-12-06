package io.eitheror.casino.contract.http

import com.thinkmorestupidless.ankka.http.Caller

/**
 * The caller's address (spec 034 FR-012, research R12): the one the platform's edge saw. ankka's edge
 * appends the peer it accepted the connection from to `X-Forwarded-For` and sets no header of its
 * own, so only the last entry is the edge's; every other statement is the caller's. The brand's own
 * player site is an authenticated caller relaying its visitor, so its `X-Real-IP` is believed, as is
 * a local caller's (a kit, a replayed recording). `X-Test-IP` is believed only on an installation
 * marked for tests, which cannot run a real-money brand.
 */
object CallerAddress:

  /** The original's name for the marking. */
  val TrustTestHeaderEnv = "CASINO_TRUST_TEST_IP_HEADER"

  /** Whether the installation is marked for tests: `true`, trimmed, in any case. */
  def trustTestHeader(env: Map[String, String] = sys.env): Boolean =
    env.get(TrustTestHeaderEnv).exists(_.trim.equalsIgnoreCase("true"))

  /** Services of the brand's own project whose statement of the visitor's address is believed. */
  val Forwarders: Set[String] = Set("player-site")

  def resolve(
      caller: Caller,
      ownProject: String,
      header: String => Option[String],
      trustTestHeader: Boolean,
      forwarders: Set[String] = Forwarders
  ): Option[String] =
    def value(name: String): Option[String] = header(name).map(_.trim).filter(_.nonEmpty)
    val lastForwarded = value("x-forwarded-for").flatMap(_.split(',').map(_.trim).filter(_.nonEmpty).lastOption)
    val testAddress   = if trustTestHeader then value("x-test-ip") else None
    val believesRelay = caller match
      case Caller.Local                                       => true
      case Caller.Service(`ownProject`, n) if forwarders(n) => true
      case _                                                  => false
    testAddress.orElse(if believesRelay then value("x-real-ip").orElse(lastForwarded) else lastForwarded)

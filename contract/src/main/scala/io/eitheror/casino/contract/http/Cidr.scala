package io.eitheror.casino.contract.http

import java.net.{Inet6Address, InetAddress}
import scala.util.Try

/**
 * One range of addresses, IPv4 or IPv6: the network's bytes and the prefix length (spec 034 FR-013,
 * the original's `handler/sourceip.go`). Only literals are read; a name is never looked up. In the
 * contract so the gateway and the modules tool read a source list by one grammar.
 */
final case class Cidr private (network: Vector[Byte], bits: Int):

  def contains(address: Vector[Byte]): Boolean =
    address.length == network.length && Cidr.masked(address, bits) == network

  override def toString: String =
    s"${InetAddress.getByAddress(network.toArray).getHostAddress}/$bits"

object Cidr:

  /**
   * A comma-separated list of ranges (`203.0.113.0/24`, `2001:db8::/32`) or bare addresses, a bare
   * address being one host (`/32`, `/128`). Entries are trimmed and blank ones skipped; any entry that
   * cannot be read refuses the whole list, since a list silently shortened or emptied would refuse the
   * provider or admit anyone.
   */
  def parseList(text: String): Either[String, Vector[Cidr]] =
    text.split(',').iterator.map(_.trim).filter(_.nonEmpty).foldLeft[Either[String, Vector[Cidr]]](Right(Vector.empty)) {
      (acc, entry) => acc.flatMap(l => parse(entry).map(l :+ _))
    }

  /** One range or bare address. */
  def parse(entry: String): Either[String, Cidr] =
    val refused = Left(s"'$entry' is not an address or a range such as 203.0.113.0/24")
    entry.trim.split("/", -1) match
      case Array(a) => address(a).map(b => Cidr(b, b.length * 8)).toRight(refused.value)
      case Array(a, n) if n.nonEmpty && n.length <= 3 && n.forall(_.isDigit) =>
        address(a) match
          case Some(b) if n.toInt <= b.length * 8 => Right(Cidr(masked(b, n.toInt), n.toInt))
          case _                                 => refused
      case _ => refused

  /** Whether `address` is in any of the ranges; an address that cannot be read is in none. */
  def contains(ranges: Vector[Cidr], address: String): Boolean =
    Cidr.address(address.trim).exists(a => ranges.exists(_.contains(a)))

  private val V4 = """(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""".r

  /**
   * An address literal's bytes: four for IPv4 (and an IPv4-mapped IPv6 address, as Go reads it), 16
   * for IPv6. IPv4 octets are decimal, at most 255, with no leading zero; IPv6 is read by the JDK, which
   * never looks a literal containing `:` up.
   */
  def address(text: String): Option[Vector[Byte]] = text match
    case V4(parts*) =>
      Option.when(parts.forall(p => p.toInt <= 255 && (p.length == 1 || p.head != '0')))(parts.map(_.toInt.toByte).toVector)
    case t if t.contains(':') && t.headOption.exists(c => c == ':' || Character.digit(c, 16) >= 0) && t.forall(c => Character.digit(c, 16) >= 0 || c == ':' || c == '.') =>
      Try(InetAddress.getByName(t)).toOption.map {
        case v6: Inet6Address => v6.getAddress.toVector
        case v4               => v4.getAddress.toVector
      }
    case _ => None

  private def masked(address: Vector[Byte], bits: Int): Vector[Byte] =
    address.zipWithIndex.map { (b, i) =>
      val keep = (bits - i * 8).max(0).min(8)
      (b & (0xff << (8 - keep))).toByte
    }

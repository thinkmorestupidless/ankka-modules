package io.eitheror.casino.contract.http

import com.thinkmorestupidless.ankka.testkit.LogCapturing

/** Spec 034 FR-013: Gigadat's source addresses, as the original's `handler/sourceip.go` reads them. */
class CidrSuite extends munit.FunSuite with LogCapturing:

  private def list(text: String): Vector[Cidr] = Cidr.parseList(text).fold(e => fail(e), identity)

  test("an IPv4 range holds the addresses inside it and none outside"):
    val l = list("203.0.113.0/24")
    assert(Cidr.contains(l, "203.0.113.0"))
    assert(Cidr.contains(l, "203.0.113.255"))
    assert(!Cidr.contains(l, "203.0.114.1"))
    assert(!Cidr.contains(l, "198.51.100.7"))

  test("a range written with host bits set is its network, as Go's ParseCIDR reads it"):
    val l = list("10.1.2.3/8")
    assert(Cidr.contains(l, "10.200.0.1"))
    assert(!Cidr.contains(l, "11.0.0.1"))

  test("an IPv6 range"):
    val l = list("2001:db8::/32")
    assert(Cidr.contains(l, "2001:db8:0:1::7"))
    assert(Cidr.contains(l, "2001:DB8::1"))
    assert(!Cidr.contains(l, "2001:db9::1"))
    assert(!Cidr.contains(l, "203.0.113.7"), "an IPv4 address is in no IPv6 range")

  test("a bare address is one host: /32 for IPv4, /128 for IPv6"):
    val l = list("198.51.100.7, 2001:db8::5")
    assert(Cidr.contains(l, "198.51.100.7"))
    assert(!Cidr.contains(l, "198.51.100.8"))
    assert(Cidr.contains(l, "2001:db8::5"))
    assert(!Cidr.contains(l, "2001:db8::6"))

  test("entries are comma-separated, trimmed, and blank ones skipped"):
    assertEquals(list(" 203.0.113.0/24 ,, 198.51.100.7 ,").size, 2)
    assertEquals(list(""), Vector.empty)
    assertEquals(list(" , "), Vector.empty)

  test("any malformed entry refuses the whole list, naming it"):
    Seq("203.0.113.0/33", "203.0.113/24", "256.1.1.1", "gigadat.example", "2001:db8::/129", "10.0.0.1/", "/8", "10.0.0.1/x",
      "1.2.3.4.5", "2001:db8:::1").foreach { bad =>
      val r = Cidr.parseList(s"203.0.113.0/24,$bad")
      assert(r.left.exists(_.contains(bad)), s"$bad: $r")
    }

  test("an address that cannot be read is in no range"):
    val l = list("0.0.0.0/0, ::/0")
    assert(!Cidr.contains(l, ""))
    assert(!Cidr.contains(l, "unknown"))
    assert(!Cidr.contains(l, "gigadat.example"), "a name is never looked up")
    assert(Cidr.contains(l, "203.0.113.7"))
    assert(Cidr.contains(l, "2001:db8::1"))

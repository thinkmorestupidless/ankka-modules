package io.eitheror.casino.contract.http

import com.thinkmorestupidless.ankka.http.Caller

/** The caller's address (spec 034 FR-012, research R12): the table of research/callers.md, case by case. */
class CallerAddressSuite extends munit.FunSuite:

  private val brand = "goldvibe"

  private def headers(pairs: (String, String)*): String => Option[String] =
    val m = pairs.map((k, v) => k.toLowerCase -> v).toMap
    name => m.get(name.toLowerCase)

  private def resolve(caller: Caller, trust: Boolean, pairs: (String, String)*): Option[String] =
    CallerAddress.resolve(caller, brand, headers(pairs*), trust)

  test("through the gateway the address is the last forwarded entry, the one the edge appended") {
    assertEquals(resolve(Caller.Gateway, false, "X-Forwarded-For" -> "198.51.100.7, 203.0.113.9"), Some("203.0.113.9"))
  }

  test("a forged first entry never wins") {
    assertEquals(resolve(Caller.Gateway, false, "X-Forwarded-For" -> "1.2.3.4, 5.6.7.8, 203.0.113.9"), Some("203.0.113.9"))
  }

  test("x-real-ip from the gateway is not believed") {
    assertEquals(resolve(Caller.Gateway, false, "X-Real-IP" -> "1.2.3.4", "X-Forwarded-For" -> "203.0.113.9"), Some("203.0.113.9"))
    assertEquals(resolve(Caller.Gateway, false, "X-Real-IP" -> "1.2.3.4"), None)
  }

  test("x-real-ip from the brand's own player site is believed, else its last forwarded entry") {
    val site = Caller.Service(brand, "player-site")
    assertEquals(resolve(site, false, "X-Real-IP" -> "198.51.100.7", "X-Forwarded-For" -> "203.0.113.9"), Some("198.51.100.7"))
    assertEquals(resolve(site, false, "X-Forwarded-For" -> "198.51.100.7, 203.0.113.9"), Some("203.0.113.9"))
  }

  test("a player site of another project, a machine and any other service are read at the last entry only") {
    for caller <- Seq(Caller.Service("spinvibe", "player-site"), Caller.Service(brand, "backoffice"), Caller.Machine("acme", "m1")) do
      assertEquals(resolve(caller, false, "X-Real-IP" -> "1.2.3.4", "X-Forwarded-For" -> "203.0.113.9"), Some("203.0.113.9"), caller.toString)
  }

  test("a local caller is read by the original's rule: x-real-ip, else the last entry") {
    assertEquals(resolve(Caller.Local, false, "X-Real-IP" -> "198.51.100.7", "X-Forwarded-For" -> "203.0.113.9"), Some("198.51.100.7"))
    assertEquals(resolve(Caller.Local, false, "X-Forwarded-For" -> "203.0.113.9"), Some("203.0.113.9"))
  }

  test("the test header is honoured only when the installation is marked for tests") {
    assertEquals(resolve(Caller.Gateway, true, "X-Test-IP" -> "5.5.5.5", "X-Forwarded-For" -> "203.0.113.9"), Some("5.5.5.5"))
    assertEquals(resolve(Caller.Gateway, false, "X-Test-IP" -> "5.5.5.5", "X-Forwarded-For" -> "203.0.113.9"), Some("203.0.113.9"))
    assertEquals(resolve(Caller.Gateway, true, "X-Forwarded-For" -> "203.0.113.9"), Some("203.0.113.9"))
  }

  test("empty and blank entries are skipped; nothing usable is no address") {
    assertEquals(resolve(Caller.Gateway, false, "X-Forwarded-For" -> "203.0.113.9, , "), Some("203.0.113.9"))
    assertEquals(resolve(Caller.Gateway, false, "X-Forwarded-For" -> "  "), None)
    assertEquals(resolve(Caller.Gateway, true, "X-Test-IP" -> " "), None)
    assertEquals(resolve(Caller.Gateway, false), None)
  }

  test("the marking for tests is read from the environment, true in any case, else false") {
    assert(CallerAddress.trustTestHeader(Map(CallerAddress.TrustTestHeaderEnv -> " TRUE ")))
    assert(!CallerAddress.trustTestHeader(Map(CallerAddress.TrustTestHeaderEnv -> "yes")))
    assert(!CallerAddress.trustTestHeader(Map.empty))
  }

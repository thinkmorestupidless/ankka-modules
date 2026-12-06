package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.ObjectMapper

import scala.collection.mutable

/**
 * The operator's device sign-in through `casino-cli` and the call to players' module change route (spec 029
 * research R7, contracts/modules-route.md), over a scripted Keycloak and players: no Keycloak is run.
 */
class ModuleRecorderSuite extends munit.FunSuite:

  private val mapper = ObjectMapper()
  private val issuer = "https://keycloak.example/realms/eitheror"

  /** A scripted HTTP exchange: each request recorded, each answer the next of `answers` for its address. */
  private final class Scripted(answers: Map[String, Vector[(Int, String)]]):
    val sent = mutable.ArrayBuffer.empty[DeviceRecorder.Request]
    private val left = mutable.Map.from(answers)
    val http: DeviceRecorder.Http = r =>
      sent += r
      left.get(r.url) match
        case Some(next +: rest) => left(r.url) = rest; Right(next)
        case _                  => Left(s"nothing scripted for ${r.url}")

  private val device = s"$issuer/protocol/openid-connect/auth/device"
  private val token  = s"$issuer/protocol/openid-connect/token"
  private val route  = "https://players-goldvibe.example/v1/casino/brands/goldvibe/modules/changes"

  private val code = """{"device_code":"dc-1","user_code":"WDJB-MJHT","verification_uri":"https://keycloak.example/realms/eitheror/device","verification_uri_complete":"https://keycloak.example/realms/eitheror/device?user_code=WDJB-MJHT","expires_in":600,"interval":5}"""
  private def tokens(access: String, expiresIn: Int = 300) = s"""{"access_token":"$access","refresh_token":"rt-$access","expires_in":$expiresIn,"token_type":"Bearer"}"""

  private def recorder(s: Scripted, now: () => Long = () => 0L, slept: mutable.ArrayBuffer[Long] = mutable.ArrayBuffer.empty) =
    DeviceRecorder(issuer, s.http, ms => slept += ms, now)

  private val casino = ModuleRecorder.Record("casino", "moved", Some("0.3.0"), "0.4.0")

  private def form(r: DeviceRecorder.Request): Map[String, String] =
    r.body.split('&').toVector.map(_.split('=')).map(kv => java.net.URLDecoder.decode(kv(0), "UTF-8") -> java.net.URLDecoder.decode(kv.lift(1).getOrElse(""), "UTF-8")).toMap

  test("the sign-in asks casino-cli for a device code, prints the address and the code, and waits out pending and slow_down") {
    val s = Scripted(Map(device -> Vector(200 -> code), token -> Vector(
      400 -> """{"error":"authorization_pending"}""", 400 -> """{"error":"slow_down"}""", 200 -> tokens("at-1"))))
    val slept = mutable.ArrayBuffer.empty[Long]
    val out   = Output.Collected()
    val session = recorder(s, slept = slept).signIn(out)
    assert(session.isRight, session.toString)
    assertEquals(form(s.sent.head), Map("client_id" -> "casino-cli", "scope" -> "openid"))
    assertEquals(out.lines.toVector, Vector(
      "sign in at https://keycloak.example/realms/eitheror/device?user_code=WDJB-MJHT (the code WDJB-MJHT) to record the modules applied: waiting"))
    val polls = s.sent.filter(_.url == token).map(form)
    assertEquals(polls.size, 3)
    assert(polls.forall(_ == Map("grant_type" -> "urn:ietf:params:oauth:grant-type:device_code", "device_code" -> "dc-1", "client_id" -> "casino-cli")))
    // the interval, then five seconds more after slow_down (RFC 8628 §3.5)
    assertEquals(slept.toVector, Vector(5000L, 5000L, 10000L))
  }

  test("a denied or expired sign-in is refused, naming why") {
    val denied = Scripted(Map(device -> Vector(200 -> code), token -> Vector(400 -> """{"error":"access_denied"}""")))
    assertEquals(recorder(denied).signIn(Output.Collected()).left.toOption, Some("the sign-in was denied (access_denied)"))
    val expired = Scripted(Map(device -> Vector(200 -> code), token -> Vector(400 -> """{"error":"expired_token"}""")))
    assertEquals(recorder(expired).signIn(Output.Collected()).left.toOption, Some("the code expired before the sign-in (expired_token)"))
    val none = Scripted(Map(device -> Vector(401 -> """{"error":"unauthorized_client"}""")))
    assertEquals(recorder(none).signIn(Output.Collected()).left.toOption,
      Some(s"Keycloak refused casino-cli's device code (401): {\"error\":\"unauthorized_client\"}"))
  }

  test("a device code refused for want of casino-cli, or of the realm, says the operators' realm has no casino-cli client") {
    val noClient = Scripted(Map(device -> Vector(401 -> """{"error":"invalid_client","error_description":"Invalid client or Invalid client credentials"}""")))
    assertEquals(recorder(noClient).signIn(Output.Collected()).left.toOption, Some(ModuleRecorder.NoCliClient))
    val noRealm = Scripted(Map(device -> Vector(404 -> """{"error":"Realm does not exist"}""")))
    assertEquals(recorder(noRealm).signIn(Output.Collected()).left.toOption, Some(ModuleRecorder.NoCliClient))
    assertEquals(ModuleRecorder.NoCliClient, "the operators' realm has no casino-cli client")
  }

  test("a 404 from the device endpoint other than Keycloak's missing realm is refused with its status and body, naming the address") {
    val proxy = Scripted(Map(device -> Vector(404 -> "<html>Not Found</html>")))
    assertEquals(recorder(proxy).signIn(Output.Collected()).left.toOption,
      Some(s"Keycloak refused casino-cli's device code at $device (404): <html>Not Found</html>"))
    val other = Scripted(Map(device -> Vector(404 -> """{"error":"Unable to find matching target resource method"}""")))
    assertEquals(recorder(other).signIn(Output.Collected()).left.toOption,
      Some(s"Keycloak refused casino-cli's device code at $device (404): {\"error\":\"Unable to find matching target resource method\"}"))
  }

  test("a device code answered 200 with no JSON is refused naming the answer, not thrown") {
    val s = Scripted(Map(device -> Vector(200 -> "<html>proxy</html>")))
    assertEquals(recorder(s).signIn(Output.Collected()).left.toOption, Some("Keycloak answered 200 with no JSON: <html>proxy</html>"))
  }

  test("a record is the body of the route with the operator's token, and 202 is recorded; any other answer is refused naming it") {
    val s = Scripted(Map(device -> Vector(200 -> code), token -> Vector(200 -> tokens("at-1")),
      route -> Vector(202 -> "{}", 403 -> """{"error":"forbidden"}""")))
    val session = recorder(s).signIn(Output.Collected()).toOption.get
    assertEquals(session.record("https://players-goldvibe.example", "goldvibe", casino), Right(()))
    val call = s.sent.last
    assertEquals((call.method, call.url), ("POST", route))
    assertEquals(call.headers.toMap.get("Authorization"), Some("Bearer at-1"))
    val body = mapper.readTree(call.body)
    assertEquals(Vector("module", "change", "version").map(body.path(_).asText()), Vector("casino", "moved", "0.4.0"))
    assert(!body.has("actor"), "the actor is the token's, never the body's")
    assertEquals(session.record("https://players-goldvibe.example", "goldvibe", casino), Left("""players answered 403: {"error":"forbidden"}"""))
  }

  test("an access token about to lapse is refreshed with its refresh token before the call, in memory") {
    var clock = 0L
    val s = Scripted(Map(device -> Vector(200 -> code), token -> Vector(200 -> tokens("at-1", expiresIn = 60), 200 -> tokens("at-2")),
      route -> Vector(202 -> "{}")))
    val session = recorder(s, now = () => clock).signIn(Output.Collected()).toOption.get
    clock = 50_000L // within 30 s of the lapse
    assertEquals(session.record("https://players-goldvibe.example", "goldvibe", casino), Right(()))
    val refresh = s.sent.filter(_.url == token).map(form).last
    assertEquals(refresh, Map("grant_type" -> "refresh_token", "refresh_token" -> "rt-at-1", "client_id" -> "casino-cli"))
    assertEquals(s.sent.last.headers.toMap.get("Authorization"), Some("Bearer at-2"))
  }

  test("the record line names the module, the change and the versions") {
    assertEquals(casino.line, "recorded casino moved 0.3.0 -> 0.4.0 (platform.modules)")
    assertEquals(ModuleRecorder.Record("core", "applied", None, "0.3.0").line, "recorded core applied 0.3.0 (platform.modules)")
  }

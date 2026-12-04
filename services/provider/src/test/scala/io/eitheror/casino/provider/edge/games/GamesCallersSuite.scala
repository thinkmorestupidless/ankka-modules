package io.eitheror.casino.provider.edge.games

import com.thinkmorestupidless.ankka.http.Caller
import com.thinkmorestupidless.ankka.testkit.LogCapturing
import io.eitheror.casino.provider.edge.ProviderTestKit

import java.util.UUID
import scala.concurrent.duration.*

/**
 * Spec 034 FR-011, D5 (research/callers.md row 10): `/v1/games` admits the game services the
 * installation names in `PROVIDER_GAMES` (the kit names `test-game` and `other-game`), no other service
 * of project `games`, and a local caller.
 */
class GamesCallersSuite extends munit.FunSuite with LogCapturing:
  override val munitTimeout: Duration = 300.seconds

  private def kit = ProviderTestKit.kit

  private def register(code: String, as: Option[Caller]) =
    val body = s"""{"name":"Callers $code","category":"slots","pageAddress":"https://games.example/$code"}"""
    kit.call("PUT", s"/v1/games/registry/$code", Some(body), as.toVector.map(kit.testKit.asCaller))

  private def code() = s"callers-${UUID.randomUUID().toString.take(8)}"

  test("a game the installation names is served") {
    val r = register(code(), Some(Caller.Service("games", "test-game")))
    assertEquals(r.status, 200, r.body)
  }

  test("a service of project games the installation does not name is refused") {
    val r = register(code(), Some(Caller.Service("games", "unnamed-game")))
    assertEquals(r.status, 403, r.body)
    assert(r.body.contains("not permitted by this endpoint's acl"), r.body)
  }

  test("a local caller is served and owns what it registers") {
    val r = register(code(), None)
    assertEquals(r.status, 200, r.body)
    assert(r.body.contains("\"owner\":\"local\""), r.body)
  }

  test("with no game named, no service is admitted, and a local caller still is") {
    import com.thinkmorestupidless.ankka.http.{Acl, AuthDecision, QueryParams, RequestContext}
    final case class At(caller: Caller) extends RequestContext:
      def method        = "PUT"
      def path          = "/v1/games/registry/x"
      def query         = QueryParams.empty
      def headers       = Vector.empty
      def remoteAddress = None
      def principal     = None
    val acl = GamesEndpoint.callers(Set.empty)
    def decide(caller: Caller) = acl match
      case Acl.Authenticate(f) => f(At(caller))
      case other               => fail(s"not an authenticating ACL: $other")
    assert(decide(Caller.Service("games", "test-game")).isInstanceOf[AuthDecision.Forbidden])
    assert(decide(Caller.Local).isInstanceOf[AuthDecision.Allow])
  }

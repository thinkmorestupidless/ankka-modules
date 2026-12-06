package io.eitheror.casino.support.api

import com.thinkmorestupidless.ankka.http.*

import java.nio.charset.StandardCharsets.UTF_8

/**
 * `/v1/casino/agent-service/<slug>`: the service's health (contracts/routes.md). No service calls it, so
 * it admits none (spec 034 FR-011, D6); spec 017 names its caller when one needs it.
 */
final class ServiceEndpoint(ctx: Ctx) extends HttpEndpoint(s"/v1/casino/agent-service/${ctx.slug}"):
  val acl: Acl = Acl.DenyAll

  get("/health") { () => Respond(Bytes("application/json", """{"status":"ok"}""".getBytes(UTF_8)), 200, Vector.empty) }

package io.eitheror.casino.rg.api

import com.fasterxml.jackson.databind.JsonNode
import com.thinkmorestupidless.ankka.core.EntityId
import com.thinkmorestupidless.ankka.http.*
import com.thinkmorestupidless.ankka.http.openapi.Description
import io.eitheror.casino.contract.http.Json as JsonBody
import io.eitheror.casino.contract.access.{RoleBags, Routes}
import io.eitheror.casino.rg.Json
import io.eitheror.casino.rg.Json.*
import io.eitheror.casino.rg.profile.*
import io.eitheror.casino.rg.settings.{BrandSettingsEntity, ChangeSettings}
import io.eitheror.casino.rg.usage.{DayAt, SessionDayEntity}

import java.time.Instant
import scala.util.Try

import Answers.*

/*
 * The three endpoints of contracts/routes.md, one prefix each with the brand's slug as a literal (R14).
 */

/** `/v1/casino/rg/<slug>`: the player's own profile; the `{player}` segment must be the token's player. */
final class PlayerEndpoint(ctx: Ctx) extends HttpEndpoint(s"/v1/casino/rg/${ctx.slug}"):
  val acl: Acl = Routes.player(ctx.slug, ctx.authenticate())

  private val profileRoutes = ProfileRoutes(ctx)

  private def mine(playerId: String)(f: => Reply): Reply =
    if !Routes.playerId(principal).contains(playerId) then refusal(403, "player_id_mismatch", "Authenticated player does not match requested player ID")
    else f

  // Spec 031: each route described for the player SDK (contracts/routes.md's player table); the
  // refusal shape is `Answers.refusal`'s, and `mine`'s 403 is every route's.
  override protected def description: Description = Described.refusals

  described(_.summary("The signed-in player's protection: limits, staged changes, sums used, break and reality check")
    .answers[Described.Protection](200).refuses(403, Described.mine).refuses(503, "service_unavailable")
    .query[String]("currency").tag("player")) {
    get("/{player}/limits") { (p: String) => mine(p)(profileRoutes.status(p, query.raw("currency"))) }
  }
  described(_.summary("Set one of the signed-in player's limits; a loosening is staged")
    .body[Described.SetLimit].answers[Described.Protection](200).refuses(403, Described.mine)
    .refuses(400, "invalid_body, unknown_limit_type, value_required, invalid_value, below_minimum_session_minutes, invalid_currency")
    .tag("player")) {
    putBody("/{player}/limits/{type}") { (p: String, t: String, body: JsonBody) => mine(p)(profileRoutes.setLimit(p, t, body.text, Actor.Player)) }
  }
  described(_.summary("Remove one of the signed-in player's limits; the removal is staged")
    .answers[Described.Protection](200).refuses(403, Described.mine).refuses(400, "unknown_limit_type, invalid_currency")
    .query[String]("currency").tag("player")) {
    delete("/{player}/limits/{type}") { (p: String, t: String) => mine(p)(profileRoutes.removeLimit(p, t, query.raw("currency"), Actor.Player)) }
  }
  described(_.summary("Take a break until an instant")
    .body[Described.SetBreak].answers[Described.Protection](200).refuses(403, Described.mine)
    .refuses(400, "invalid_body, until_required, invalid_until, break_too_short, break_too_long").refuses(409, "break_active")
    .tag("player")) {
    putBody("/{player}/cooling-off") { (p: String, body: JsonBody) => mine(p)(profileRoutes.setBreak(p, body.text, Actor.Player)) }
  }
  described(_.summary("Exclude the signed-in player permanently")
    .answers[Described.Excluded](200).refuses(403, Described.mine).refuses(409, "already_excluded").tag("player")) {
    put("/{player}/permanent-exclusion") { (p: String) => mine(p)(profileRoutes.exclude(p, "permanent", Actor.Player)) }
  }
  described(_.summary("Ask to return from an ended self-exclusion; the player is reinstated after the cooling period")
    .answers[Described.ReturnRequested](202).refuses(403, Described.mine)
    .refuses(409, "not_excluded, exclusion_permanent, exclusion_not_ended, return_requested").tag("player")) {
    post("/{player}/return") { (p: String) => mine(p)(profileRoutes.requestReturn(p, Actor.Player)) }
  }
  described(_.summary("The signed-in player's protection history, newest first")
    .answers[Vector[Described.HistoryEntry]](200).refuses(403, Described.mine).refuses(503, "service_unavailable").tag("player")) {
    get("/{player}/history") { (p: String) => mine(p)(profileRoutes.history(p)) }
  }
  described(_.summary("Set the signed-in player's reality-check interval: 15, 30, 45 or 60 minutes")
    .body[Described.SetRealityCheck].answers[Described.Protection](200).refuses(403, Described.mine)
    .refuses(400, "invalid_body, interval_required, invalid_interval").tag("player")) {
    putBody("/{player}/reality-check") { (p: String, body: JsonBody) => mine(p)(profileRoutes.setRealityCheck(p, body.text)) }
  }
  described(_.summary("Turn off the signed-in player's reality checks")
    .answers[Described.Protection](200).refuses(403, Described.mine).tag("player")) {
    delete("/{player}/reality-check") { (p: String) => mine(p)(profileRoutes.removeRealityCheck(p)) }
  }
  described(_.summary("Acknowledge a reality check in one of the player's game sessions of today or yesterday")
    .body[Described.Acknowledge].answers[Described.Acknowledged](200).refuses(403, Described.mine)
    .refuses(400, "invalid_body").refuses(404, "session_not_found").tag("player")) {
    postBody("/{player}/reality-check/acknowledge") { (p: String, body: JsonBody) => mine(p)(profileRoutes.acknowledge(p, body.text)) }
  }

/**
 * `/v1/casino/backoffice/<slug>/rg`: the brand's operators (FR-004, FR-016, FR-019, FR-025, FR-026, FR-029),
 * each route requiring one permission of the brand's roles as `bags` last read them (spec 030 amendment G1,
 * `Routes.operatorMay`): `protection.read` for the reads, `protection.change` for limits, breaks,
 * self-exclusion, the return and cases, `config.brand` for changing the brand's protection settings.
 */
final class OperatorEndpoint(ctx: Ctx, bags: RoleBags) extends HttpEndpoint(s"/v1/casino/backoffice/${ctx.slug}/rg"):
  private def may(permission: String): Acl = Routes.operatorMay(ctx.slug, permission, bags, ctx.authenticate())

  // every route names its own permission; this is never reached
  val acl: Acl = Acl.DenyAll

  private val profileRoutes = ProfileRoutes(ctx)
  private def operator = Actor.operator(principal.subject)
  private def body(text: String)(f: JsonNode => Reply): Reply = Json.parseObject(text).fold(badBody)(f)

  private def settingsBody(s: io.eitheror.casino.rg.settings.BrandSettings) =
    Json.obj("minSessionMinutes" -> s.minSessionMinutes, "maxBreakDays" -> s.maxBreakDays, "capturedOverLimit" -> s.capturedOverLimit)

  withAcl(may("protection.read")) {
    get("/settings") { () => ok(settingsBody(ctx.brandSettings)) }
  }
  withAcl(may("config.brand")) {
    putBody("/settings") { (text: String) =>
      body(text) { b =>
        def int(f: String): Either[String, Option[Int]] =
          if b.text(f).isEmpty then Right(None) else b.long(f).filter(_.isValidInt).map(v => Some(v.toInt)).toRight(f)
        // a choice that is not text is refused as a value out of range is, by the entity's own check
        val captured = Option(b.get("capturedOverLimit")).filterNot(_.isNull).map(n => if n.isTextual then n.asText.trim else n.toString)
        (for m <- int("minSessionMinutes"); d <- int("maxBreakDays")
         yield ChangeSettings(m, d, principal.subject, ctx.now(), captured)) match
          case Left(field) => refusal(400, "invalid_setting", s"$field is not a whole number", "field" -> field)
          case Right(c) =>
            val a = ctx.clients.componentClient.forEventSourcedEntity(EntityId(ctx.slug)).call(BrandSettingsEntity.change).invoke(c)
            def why(field: String) =
              if field == "capturedOverLimit" then s"$field is credit or refuse" else s"$field is out of range"
            a.refusal.fold(ok(settingsBody(a.settings)))(code => refusal(400, code, why(a.field.getOrElse("")), "field" -> a.field))
      }
    }
  }

  /**
   * The brand's cases (spec 030 G2): `status` `open` or `closed` (none, or `all`, for every one), oldest opened
   * first; `page` from 1 and `pageSize` from 1 to 200 (50 by default); a value out of range is a 400 naming it.
   */
  withAcl(may("protection.read")) {
    get("/cases") { () => OperatorEndpoint.cases(ctx, query.raw) }
  }

  withAcl(may("protection.read")) {
    get("/{player}") { (p: String) =>
      Try(ctx.state(p)).fold(_ => refusal(503, "service_unavailable", "The profile cannot be read"),
        s => ok(Render.full(ctx, s.copy(playerId = p), query.raw("currency"))))
    }
  }

  /**
   * The player's history for an operator (spec 030 G3): what the player's own `{player}/history` answers, newest
   * first; `from` (inclusive) and `to` (exclusive), ISO instants, bound it.
   */
  withAcl(may("protection.read")) {
    get("/{player}/history") { (p: String) =>
      OperatorEndpoint.period(query.raw) match
        case Left(field) => refusal(400, "invalid_request", s"$field is not an ISO instant", "field" -> field)
        case Right((from, to)) =>
          Try(ctx.state(p)).fold(_ => refusal(503, "service_unavailable", "The history cannot be read"), s =>
            ok(Render.history(s.copy(history = s.history.filter(h => from.forall(!h.occurredAt.isBefore(_)) && to.forall(h.occurredAt.isBefore))))))
    }
  }

  private def caseReply(status: Int)(a: ProfileAnswer): Reply =
    a.refusal.fold(a.caseId.flatMap(a.state.caseOf).fold(refusal(404, "case_not_found", "No such case"))(c => json(status, Render.rgCase(c))))(refused)

  withAcl(may("protection.change")) {
    putBody("/{player}/limits/{type}") { (p: String, t: String, text: String) => profileRoutes.setLimit(p, t, text, operator) }
    delete("/{player}/limits/{type}") { (p: String, t: String) => profileRoutes.removeLimit(p, t, query.raw("currency"), operator) }
    putBody("/{player}/cooling-off") { (p: String, text: String) => profileRoutes.setBreak(p, text, operator) }
    postBody("/{player}/cooling-off/lift") { (p: String, text: String) => profileRoutes.liftBreak(p, text, principal.subject) }
    postBody("/{player}/self-exclude") { (p: String, text: String) =>
      body(text)(b => profileRoutes.exclude(p, b.textOr("period", ""), operator))
    }
    post("/{player}/return") { (p: String) => profileRoutes.requestReturn(p, operator) }

    postBody("/{player}/cases") { (p: String, text: String) =>
      body(text)(b => caseReply(201)(ctx.profile(p).call(ProfileEntity.openCase)
        .invoke(OpenCase(p, b.textOr("caseType", ""), b.textOr("note", ""), principal.subject, ctx.now()))))
    }
    postBody("/{player}/cases/{caseId}/notes") { (p: String, c: String, text: String) =>
      body(text)(b => caseReply(200)(ctx.profile(p).call(ProfileEntity.noteCase).invoke(NoteCase(c, b.textOr("note", ""), principal.subject, ctx.now()))))
    }
    postBody("/{player}/cases/{caseId}/close") { (p: String, c: String, text: String) =>
      body(text)(b => caseReply(200)(ctx.profile(p).call(ProfileEntity.closeCase).invoke(CloseCase(c, b.textOr("reason", ""), principal.subject, ctx.now()))))
    }
  }

object OperatorEndpoint:
  /** `from` and `to` as instants when given; Left names the first that is not one. */
  def period(q: String => Option[String]): Either[String, (Option[Instant], Option[Instant])] =
    def instant(name: String): Either[String, Option[Instant]] =
      q(name).map(_.trim).filter(_.nonEmpty).fold(Right(None))(v => Try(Instant.parse(v)).toOption.map(Some(_)).toRight(name))
    for f <- instant("from"); t <- instant("to") yield (f, t)

  /** The query as a status, a page and a page size, or the first parameter that is not valid. */
  def casesQuery(q: String => Option[String]): Either[String, (Option[String], Int, Int)] =
    def opt(name: String) = q(name).map(_.trim).filter(_.nonEmpty)
    def number(name: String, default: Int, max: Int) =
      opt(name).fold[Either[String, Int]](Right(default))(v => v.toIntOption.filter(n => n >= 1 && n <= max).toRight(name))
    for
      status <- opt("status").map(_.toLowerCase) match
        case None | Some("all")                           => Right(None)
        case Some(s) if io.eitheror.casino.rg.cases.CasesView.Statuses(s) => Right(Some(s))
        case Some(_)                                      => Left("status")
      page <- number("page", 1, 1_000_000)
      size <- number("pageSize", 50, io.eitheror.casino.rg.cases.CasesView.MaxPageSize)
    yield (status, page, size)

  def cases(ctx: Ctx, q: String => Option[String]): Reply =
    import io.eitheror.casino.rg.cases.CasesView
    casesQuery(q) match
      case Left(field) => refusal(400, "invalid_request", s"$field is not a valid value", "field" -> field)
      case Right((status, page, size)) =>
        val p = CasesView.page(ctx.clients.viewClient, status, page, size)
        ok(Json.obj("cases" -> Json.arr(p.rows.map { r =>
          Json.obj("caseId" -> r.caseId, "playerId" -> r.playerId, "caseType" -> r.caseType, "trigger" -> r.trigger, "status" -> r.status,
            "openedAt" -> CasesView.instant(r.openedAt), "closesAt" -> r.closesAt.map(CasesView.instant),
            "closedAt" -> r.closedAt.map(CasesView.instant), "closeReason" -> r.closeReason,
            "paymentId" -> r.paymentId, "amount" -> r.amount, "currency" -> r.currency, "credited" -> r.credited)
        }*), "total" -> p.total, "page" -> p.page, "pageSize" -> p.pageSize))

/**
 * `/v1/casino/brands/<slug>/rg`: the checks the brand's services ask (FR-007 to FR-011), the GAMSTOP
 * report (FR-022), and erasure and export (FR-032). Every check is one profile read and the request's
 * figures, no call out; an unreadable request is `400`, which every caller takes as a refusal.
 */
final class ServiceEndpoint(ctx: Ctx, bags: RoleBags) extends HttpEndpoint(s"/v1/casino/brands/${ctx.slug}/rg"):
  /** Each route group names its callers (spec 034 FR-011); nothing is admitted by the endpoint alone. */
  val acl: Acl = Acl.DenyAll

  // spec 030 G4 (F): the views' freshness, for an operator who may read protection; no service reads it (spec 034 D7)
  withAcl(Routes.operatorMay(ctx.slug, "protection.read", bags, ctx.authenticate())) {
    get("/status") { () =>
      io.eitheror.casino.rg.freshness.Freshness.answer(io.eitheror.casino.rg.freshness.Freshness.of(ctx.clients.componentClient))
    }
  }

  private def body(text: String)(f: JsonNode => Reply): Reply = Json.parseObject(text).fold(badBody)(f)

  private def check(a: CheckAnswer): Reply =
    ok(Json.obj("decision" -> a.decision, "endsAt" -> a.endsAt.map(_.toString), "period" -> a.period, "limit" -> a.limit,
      "used" -> a.used, "remaining" -> a.remaining))

  private def figures(b: JsonNode, names: (String, String, String)): Option[Sums] =
    for x <- b.long(names._1); y <- b.long(names._2); z <- b.long(names._3) yield Sums(x, y, z)

  withAcl(Routes.serviceOf("wallet", "players")) {
    postBody("/may-deposit") { (text: String) =>
      body(text) { b =>
        (b.text("playerId"), b.text("currency"), b.long("amount"), figures(b, ("last24h", "last7d", "last30d"))) match
          case (Some(p), Some(c), Some(amount), Some(sums)) =>
            val a = Checks.mayDeposit(ctx.state(p), ctx.now(), c, amount, sums)
            // over a limit, what the brand does with a deposit a provider has already captured (034 FR-004)
            if a.decision == Checks.OverLimit then
              val o = Json.obj("decision" -> a.decision, "period" -> a.period, "limit" -> a.limit, "used" -> a.used, "remaining" -> a.remaining,
                "captured" -> ctx.brandSettings.capturedOverLimit)
              ok(o)
            else check(a)
          case _ => refusal(400, "invalid_body", "playerId, currency, amount, last24h, last7d and last30d are required")
      }
    }
  }

  /**
   * A captured deposit's case (034 FR-004, FR-017; contracts/wire.md), asked by the wallet's deposit flow after the
   * deposit's outcome: one case per payment, a repeat answered with the first.
   */
  withAcl(Routes.serviceOf("wallet")) {
    postBody("/deposit-cases") { (text: String) =>
      body(text) { b =>
        (b.text("playerId"), b.text("paymentId"), b.text("currency"), b.long("amount"), b.text("reason"), b.bool("credited")) match
          case (Some(p), Some(payment), Some(c), Some(amount), Some(reason), Some(credited)) =>
            val a = ctx.profile(p).call(ProfileEntity.openDepositCase).invoke(OpenDepositCase(p, payment, c, amount, reason, credited,
              b.text("period"), b.long("limit"), b.long("used"), ctx.now()))
            a.refusal.fold(a.caseId.flatMap(a.state.caseOf).fold(refusal(404, "case_not_found", "No such case"))(rc =>
              ok(Json.obj("caseId" -> rc.caseId, "type" -> rc.caseType, "status" -> rc.status))))(refused)
          case _ => refusal(400, "invalid_body", "playerId, paymentId, currency, amount, reason and credited are required")
      }
    }
  }
  // exchange asks it with an order's cost (spec 023 FR-002).
  withAcl(Routes.serviceOf("game-provider", "wallet", "exchange")) {
    postBody("/may-bet") { (text: String) =>
      body(text) { b =>
        (b.text("playerId"), b.text("currency"), b.long("amount")) match
          case (Some(p), Some(c), Some(amount)) =>
            check(Checks.mayBet(ctx.state(p), ctx.now(), c, amount, figures(b, ("lossLast24h", "lossLast7d", "lossLast30d"))))
          case _ => refusal(400, "invalid_body", "playerId, currency and amount are required")
      }
    }
  }
  withAcl(Routes.serviceOf("game-provider")) {
    get("/{player}/may-play") { (p: String) =>
      val now  = ctx.now()
      val used = ctx.clients.componentClient.forKeyValueEntity(EntityId(SessionDayEntity.id(p, now))).call(SessionDayEntity.get)
        .invoke(DayAt(now)).minutesUsed
      val state = ctx.state(p)
      val a     = Checks.mayPlay(state, now, used)
      // 034 F1: the in-force daily deposit limits, minor units by currency, from which game-provider bands
      // ST8's bet limits; in both answers, as the band is asked of a refused player too (`player_profile`).
      val daily = Json.obj()
      state.limits.values.toVector.filter(_.key.kind == LimitType.DepositDaily).flatMap(l => l.key.currency.map(_ -> l.value))
        .sortBy(_._1).foreach((c, v) => daily.put(c, v): Unit)
      json(if a.allowed then 200 else 403, Json.obj("allowed" -> a.allowed, "reason" -> a.reason,
        "coolingOffUntil" -> a.coolingOffUntil.map(_.toString), "limitMinutes" -> a.limitMinutes, "usedMinutes" -> a.usedMinutes,
        "sessionLimitMinutes" -> a.sessionLimitMinutes, "minutesUsed" -> a.minutesUsed, "dailyDepositLimits" -> daily))
    }
  }
  withAcl(Routes.serviceOf("players")) {
    postBody("/may-log-in") { (text: String) =>
      body(text)(b => b.text("playerId").fold(refusal(400, "invalid_body", "playerId is required"))(p =>
        check(Checks.mayLogIn(ctx.state(p), ctx.now()))))
    }
    postBody("/gamstop-refusal") { (text: String) =>
      body(text) { b =>
        (b.text("playerId"), b.text("result")) match
          case (Some(p), Some(r)) if Set("excluded", "api_error", "timeout")(r) =>
            ctx.profile(p).call(ProfileEntity.recordThirdParty).invoke(RecordThirdParty(p, r, ctx.now())): Unit
            noContent
          case _ => refusal(400, "invalid_body", "playerId and a result of excluded, api_error or timeout are required")
      }
    }
    post("/erasure/players/{player}") { (p: String) =>
      val at = ctx.now()
      ctx.profile(p).call(ProfileEntity.erase).invoke(Erase(at)): Unit
      ok(Json.obj("service" -> "responsible-gambling", "playerId" -> p, "erasedAt" -> at.toString,
        "erased" -> Json.arr("caseNotes", "closeNotes", "breakReasons"), "kept" -> Json.arr("limits", "cases", "history")))
    }
    get("/exports/players/{player}") { (p: String) =>
      val s = ctx.state(p).copy(playerId = p)
      ok(Json.obj("service" -> "responsible-gambling", "playerId" -> p, "records" -> Render.full(ctx, s, None)))
    }
  }

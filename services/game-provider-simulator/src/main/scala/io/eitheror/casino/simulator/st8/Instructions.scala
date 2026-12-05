package io.eitheror.casino.simulator.st8

import io.eitheror.casino.provider.st8.*

import com.thinkmorestupidless.ankka.core.{CommandError, EntityId}
import com.thinkmorestupidless.ankka.http.*
import io.eitheror.casino.simulator.Simulator
import io.eitheror.casino.simulator.api.Access
import io.eitheror.casino.provider.core.*
import io.eitheror.casino.simulator.core.*
import io.eitheror.casino.provider.st8.GoJson.Value.*

import java.util.UUID

/**
 * The instruction routes (FR-014; `main.go:809-1024, 361-465`), with the stand-in's bodies, so the
 * original's tests drive the simulator unchanged. In the default scenario each instruction is sent
 * once and the brand's answer returned verbatim. Under a scripted scenario an instruction is the
 * step the scenario waits for: the scenario sends it, with its own schedule, and the first answer is
 * returned as the stand-in would return it.
 */
final class Instructions(sim: Simulator) extends HttpEndpoint("/test"):

  val acl: Acl = Access.public

  private def newId(): String = UUID.randomUUID().toString

  get("/session/{token}") { (token: String) =>
    sim.play.session(token).filter(_.launched) match
      case None => Http.error(404, "session not found")
      case Some(s) =>
        Http.json(200, GoJson.obj(
          "launchToken" -> Str(s.launchToken), "walletToken" -> Str(s.walletToken.getOrElse("")), "playerId" -> Str(s.playerId),
          "currency" -> Str(s.currency), "gameCode" -> Str(s.gameCode)
        ))
  }

  /** The session an instruction names, ready to send on: 404 unknown, 409 before the game page's check. */
  private def ready(body: Http.Body)(f: Session => Http.Answer): Http.Answer =
    sim.play.session(body.string("launchToken")).filter(_.launched) match
      case None                          => Http.error(404, "session not found")
      case Some(s) if s.walletToken.forall(_.isEmpty) => Http.error(409, "wallet token not set — game page not loaded yet")
      case Some(s)                       => f(s)

  postBody("/bet") { (text: String) =>
    Http.read(text, strings = Set("launchToken", "amount", "currency", "roundId", "transactionId", "gameCode")).fold(Http.badRequest) { body =>
      ready(body) { s =>
        val call = Call("debit", s.walletToken, Some(orNew(body.string("transactionId"))), Some(orNew(body.string("roundId"))),
          Some(or(body.string("currency"), s.currency)), Some(body.string("amount")), Some("debit"), Some(or(body.string("gameCode"), s.gameCode)), None, None, None)
        instruct(s, call)
      }
    }
  }

  postBody("/win") { (text: String) =>
    Http.read(text, strings = Set("launchToken", "roundId", "amount", "currency", "transactionId")).fold(Http.badRequest) { body =>
      ready(body) { s =>
        val call = Call("credit", s.walletToken, Some(orNew(body.string("transactionId"))), Some(body.string("roundId")),
          Some(or(body.string("currency"), s.currency)), Some(body.string("amount")), Some("credit"), Some(s.gameCode), None, None, None)
        instruct(s, call)
      }
    }
  }

  postBody("/lose") { (text: String) =>
    Http.read(text, strings = Set("launchToken", "roundId", "currency", "transactionId")).fold(Http.badRequest) { body =>
      ready(body) { s =>
        val call = Call("credit", s.walletToken, Some(orNew(body.string("transactionId"))), Some(body.string("roundId")),
          Some(or(body.string("currency"), s.currency)), Some("0.00"), Some("credit"), Some(s.gameCode), None, None, None)
        instruct(s, call)
      }
    }
  }

  postBody("/cancel") { (text: String) =>
    Http.read(text, strings = Set("launchToken", "roundId", "cancelId", "transactionId", "currency")).fold(Http.badRequest) { body =>
      ready(body) { s =>
        val call = Call("cancel", s.walletToken, Some(body.string("transactionId")), Some(body.string("roundId")),
          Some(or(body.string("currency"), s.currency)), None, None, None, Some(orNew(body.string("cancelId"))), None, None)
        instruct(s, call)
      }
    }
  }

  /**
   * One provisioned free round, played as ST8 plays it (`main.go:361-478`; spec 034 FR-009): a
   * zero-stake `free_debit`, a `free_credit` of the win and, after a non-zero win, a trailing
   * `free_credit` of 0.00, all on one round. `trailingZeroCredit` (default true) switches the
   * trailing credit. New to the simulator, not in `fake-st8`: `batch` spends the whole instance as
   * that one round, and `noDebit` sends the `free_credit` alone on a new round, with no trailing
   * credit (shapes inferred from the original's adapter, spec 020 "Changes from the original").
   */
  postBody("/free-spin") { (text: String) =>
    Http.read(text, strings = Set("launchToken", "winAmount", "roundId", "transactionId"), booleans = Set("trailingZeroCredit", "batch", "noDebit"))
      .fold(Http.badRequest) { body =>
      ready(body) { s =>
        val round    = orNew(body.string("roundId"))
        val batch    = flag(body, "batch", default = false)
        val noDebit  = flag(body, "noDebit", default = false)
        val trailing = !noDebit && flag(body, "trailingZeroCredit", default = true) && Instructions.nonZero(body.string("winAmount"))
        val spent =
          try Right(sim.client.forKeyValueEntity(EntityId(BonusBook.Id)).call(BonusBook.spend).invoke(BonusBook.Spend(s.playerId, s.gameCode, s.currency, all = batch)))
          catch case _: CommandError => Left(Http.json(409, GoJson.strings("error" -> "no_free_rounds")))
        spent match
          case Left(refused) => refused
          case Right(free) =>
            val wait = Wiring.brands.answerWait(s.brand)
            def call(kind: String, transactionId: String, amount: String, providerKind: String) =
              Call(kind, s.walletToken, Some(transactionId), Some(round), Some(free.currency), Some(amount), Some(providerKind), Some(s.gameCode), None, None, None)
            /** Sends one callback on the session as it now stands; the brand's answer, or the 502 the stand-in answers. */
            def send(c: Call, what: String): Either[Http.Answer, GoJson.Value] =
              val sent = sim.play.send(sim.play.session(s.launchToken).getOrElse(s), c, "stub", "current", wait, None)
              sim.play.end(sent.callbackId, sent)
              sent.attempt.httpStatus match
                case None    => Left(Http.error(502, s"adapter $what error: ${sent.attempt.error.getOrElse("no answer")}"))
                case Some(_) => Right(Instructions.embedded(sent.attempt))
            val answered = for
              debit  <- if noDebit then Right(None) else send(call("debit", newId(), "0.00", "free_debit"), "free_debit").map(Some(_))
              credit <- send(call("credit", orNew(body.string("transactionId")), body.string("winAmount"), "free_credit"), "credit")
              last   <- if trailing then send(call("credit", newId(), "0.00", "free_credit"), "trailing free_credit").map(Some(_)) else Right(None)
            yield Instructions.freeSpinAnswer(round, free.remaining, debit, credit, last)
            answered.merge
      }
    }
  }

  get("/bonus/{id}") { (id: String) =>
    try
      val b = sim.client.forKeyValueEntity(EntityId(BonusBook.Id)).call(BonusBook.get).invoke(id)
      Http.json(200, GoJson.sorted(
        "bonusId" -> Str(b.bonusId), "count" -> Num(b.count.toString), "currency" -> Str(b.currency), "gameCodes" -> GoJson.strArr(b.gameCodes),
        "instances" -> GoJson.sorted(b.instances.toVector.map((p, i) => p -> GoJson.sorted("remaining" -> Num(i.remaining.toString), "status" -> Str(i.status)))*),
        "players" -> GoJson.strArr(b.players), "site" -> Str(b.site), "type" -> Str(b.bonusType), "value" -> Str(b.value)
      ))
    catch case _: CommandError => Http.error(404, "bonus not found")
  }

  /**
   * Sends an instruction. The default scenario sends once and proxies the answer verbatim; a scripted
   * one hands the instruction to the session's `ScenarioPlay` and answers with its first attempt.
   */
  private def instruct(s: Session, call: Call): Http.Answer =
    val wait = Wiring.brands.answerWait(s.brand)
    if s.scenario == "default" then
      val sent = sim.play.send(s, call, "stub", "current", wait, None)
      sim.play.end(sent.callbackId, sent)
      Instructions.verbatim(sent.attempt)
    else
      val callbackId = newId()
      val fields = Map(
        "transactionId" -> call.transactionId, "round" -> call.round, "currency" -> call.currency, "amount" -> call.amount,
        "gameCode" -> call.gameCode, "cancelId" -> call.cancelId
      ).collect { case (k, Some(v)) => k -> v }
      try
        sim.client.forWorkflow(EntityId(s.launchToken)).call(ScenarioPlay.instruct).invoke(Pending(call.kind, fields, callbackId))
        firstAttempt(callbackId, wait).fold(Http.error(502, "adapter error: the scenario sent nothing"))(Instructions.verbatim)
      catch case e: CommandError => Http.error(409, e.message)

  private def firstAttempt(callbackId: String, wait: scala.concurrent.duration.FiniteDuration): Option[Attempt] =
    val deadline = System.nanoTime() + (wait.toNanos + 10_000_000_000L)
    var found    = Option.empty[Attempt]
    while found.isEmpty && System.nanoTime() < deadline do
      found =
        try sim.client.forEventSourcedEntity(EntityId(callbackId)).call(CallbackEntity.get).invoke().attempts.headOption
        catch case _: CommandError => None
      if found.isEmpty then Thread.sleep(50)
    found

  private def orNew(v: String): String          = if v.isEmpty then newId() else v
  private def flag(body: Http.Body, field: String, default: Boolean): Boolean =
    Option(body.raw.get(field)).filter(_.isBoolean).fold(default)(_.asBoolean())
  private def or(v: String, other: String): String = if v.isEmpty then other else v

object Instructions:
  /** `/test/free-spin`'s answer, keys sorted as `writeJSON` writes a map: a call not sent is `null`. */
  def freeSpinAnswer(round: String, remaining: Int, debit: Option[GoJson.Value], credit: GoJson.Value, trailingCredit: Option[GoJson.Value]): Http.Answer =
    Http.json(200, GoJson.sorted(
      "credit" -> credit, "debit" -> debit.getOrElse(Null), "remaining" -> Num(remaining.toString), "roundId" -> Str(round),
      "trailingCredit" -> trailingCredit.getOrElse(Null)
    ))

  /** `wantTrailingZeroCredit`'s test of the win: a number, and not zero. */
  def nonZero(amount: String): Boolean = scala.util.Try(BigDecimal(amount.trim)).toOption.exists(_ != 0)

  /** `proxyAdapterResponse`: the status and body verbatim; `502 adapter error: …` when the brand did not answer. */
  def verbatim(a: Attempt): Http.Answer =
    a.httpStatus match
      case Some(status) => Http.proxied(status, a.answer.getOrElse("").getBytes("UTF-8"))
      case None         => Http.error(502, s"adapter error: ${a.error.getOrElse("no answer")}")

  /** `readAdapterJSON`: the answer decoded and re-encoded, or the raw text when it is not JSON. */
  def embedded(a: Attempt): GoJson.Value =
    val text = a.answer.getOrElse("")
    scala.util.Try(com.fasterxml.jackson.databind.ObjectMapper().readTree(text)).toOption.filter(_ != null)
      .map(GoJson.fromJackson).getOrElse(Str(text))

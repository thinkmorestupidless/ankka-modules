package io.eitheror.casino.wallet.it

import com.thinkmorestupidless.ankka.core.ComponentDescriptor
import com.thinkmorestupidless.ankka.http.Caller
import com.thinkmorestupidless.ankka.sdk.ServiceResponse
import com.thinkmorestupidless.ankka.testkit.ScriptedService
import io.eitheror.casino.wallet.WalletService
import io.eitheror.casino.wallet.api.{DepositCaseRequest, ResponsibleGambling}
import io.eitheror.casino.wallet.deposits.DepositWorkflow
import io.eitheror.casino.wallet.entity.WalletEntity

import java.nio.charset.StandardCharsets.UTF_8
import scala.concurrent.duration.*

/**
 * The deposit flow asking `responsible-gambling` through ankka's service client, as it does in a
 * cluster (FR-022; spec 010 FR-011), against a scripted `responsible-gambling` on loopback. The
 * other suites give the flow a fake, which is how the two defects spec 005 T072 found in a cluster
 * passed every suite: the call hopped off the step's thread, where ankka refuses it, and the flow
 * kept `RG_UNAVAILABLE` as final. Each test here fails on one of them.
 */
class ResponsibleGamblingItSuite extends Harness:

  private val scripted = ScriptedService.start()
  private val merchant = Caller.Service("payments", "merchant")

  /** While above zero, the case call throws inside the step instead of answering (review: a fault must not fail the flow). */
  private val casesThrowing = java.util.concurrent.atomic.AtomicInteger(0)

  override def components: Seq[ComponentDescriptor] =
    WalletService.components { services =>
      val real = ResponsibleGambling.http(services, brand)
      new ResponsibleGambling:
        def mayBet(playerId: String, currency: String, amount: Long) = real.mayBet(playerId, currency, amount)
        def mayDeposit(playerId: String, currency: String, amount: Long, sums: io.eitheror.casino.wallet.entity.DepositSums) =
          real.mayDeposit(playerId, currency, amount, sums)
        def openDepositCase(request: DepositCaseRequest) =
          if casesThrowing.getAndUpdate(n => math.max(0, n - 1)) > 0 then throw IllegalStateException("a fault inside open-case")
          real.openDepositCase(request)
    }

  override def localServices: Map[String, String] = Map(ResponsibleGambling.ServiceName -> scripted.address)

  override def afterAll(): Unit =
    try super.afterAll()
    finally
      walletLogger.detachAppender(logged): Unit
      scripted.stop()

  override def beforeEach(context: BeforeEach): Unit =
    scripted.clear()
    scripted.delay(Duration.Zero)
    casesFailing.set(0)
    casesFailWith = 503
    casesThrowing.set(0)
    logged.list.clear()
    answer("""{"decision":"allowed"}""")

  private val casesPath = s"/v1/casino/brands/$brand/rg/deposit-cases"

  /** What `may-deposit` answers; `deposit-cases` answers its case, or 503 while `casesFailing` is above zero. */
  @volatile private var mayDepositAnswer = """{"decision":"allowed"}"""
  private val casesFailing = java.util.concurrent.atomic.AtomicInteger(0)
  @volatile private var casesFailWith = 503

  /** What the wallet logged, from the suite's start. */
  private def walletLogger = org.slf4j.LoggerFactory.getLogger("io.eitheror.casino.wallet").asInstanceOf[ch.qos.logback.classic.Logger]
  private lazy val logged =
    val a = ch.qos.logback.core.read.ListAppender[ch.qos.logback.classic.spi.ILoggingEvent]()
    a.setContext(org.slf4j.LoggerFactory.getILoggerFactory.asInstanceOf[ch.qos.logback.classic.LoggerContext])
    a.start()
    walletLogger.addAppender(a)
    a
  private def warnings: Vector[String] =
    import scala.jdk.CollectionConverters.*
    logged.list.asScala.toVector.filter(_.getLevel == ch.qos.logback.classic.Level.WARN).map(_.getFormattedMessage)

  private def answer(json: String): Unit = mayDepositAnswer = json

  scripted.answer { r =>
    if r.path == casesPath then
      if casesFailing.getAndUpdate(n => math.max(0, n - 1)) > 0 then ServiceResponse(casesFailWith, "application/json", "{}".getBytes(UTF_8), Vector.empty)
      else ServiceResponse(200, "application/json", """{"caseId":"c-1","type":"deposit_limit","status":"open"}""".getBytes(UTF_8), Vector.empty)
    else ServiceResponse(200, "application/json", mayDepositAnswer.getBytes(UTF_8), Vector.empty)
  }

  private def casesAsked(player: String): Vector[ScriptedService.Request] =
    scripted.requests.filter(r => r.path == casesPath && r.text.contains(s""""playerId":"$player""""))

  private def deposit(player: String, paymentId: String, amount: Long): (Int, String) =
    send("POST", s"${wallet(player)}/deposits",
      Some(s"""{"paymentId":"$paymentId","amount":$amount,"terminal":"t1","psp":"dreamzpay","scheme":"card","paymentProvider":"dreamzpay"}"""),
      as = merchant)

  private def balance(player: String): Option[String] = field(send("GET", s"${wallet(player)}/balance")._2, "realBalance")

  private def asked(player: String): Vector[ScriptedService.Request] =
    scripted.requests.filter(r => r.path == ResponsibleGambling.mayDepositPath(brand) && r.text.contains(s""""playerId":"$player""""))

  test("the flow's step asks may-deposit through the service client, with the wallet's sums, and credits what is allowed") {
    assertEquals(field(deposit("http1", "pay-1", 5000)._2, "realBalance"), Some("5000"))
    val requests = asked("http1")
    assertEquals(requests.map(_.method), Vector("POST"))
    val body = requests.head.text
    assert(body.contains("\"currency\":\"EUR\"") && body.contains("\"amount\":5000") && body.contains("\"last24h\":0"), body)
    assertEquals(requests.head.contentType, Some("application/json"))
  }

  test("no answer within the client's 500 ms refuses as RG_UNAVAILABLE within the bound, and the same deposit arriving once it answers is checked again and credited") {
    scripted.delay(3.seconds)
    val started        = System.nanoTime()
    val (status, body) = deposit("http2", "pay-2", 5000)
    val elapsed        = (System.nanoTime() - started).nanos
    assertEquals((status, field(body, "error")), (503, Some("RG_UNAVAILABLE")))
    assert(elapsed < 2.seconds, s"the refusal took ${elapsed.toMillis} ms: the wait is not the service client's 500 ms")
    assertEquals(balance("http2"), Some("0"))
    assert(testKit.componentClient.forEventSourcedEntity(WalletEntity.id("http2", "EUR")).call(WalletEntity.outcomeOf).invoke("pay-2").isEmpty,
      "the wallet saw a deposit responsible-gambling never answered")

    scripted.delay(Duration.Zero)
    assertEquals(field(deposit("http2", "pay-2", 5000)._2, "realBalance"), Some("5000"))
    assertEquals(asked("http2").size, 2, "the check did not run again")
    // Credited once: the third arrival is the first outcome, and asks nothing.
    assertEquals(field(deposit("http2", "pay-2", 5000)._2, "realBalance"), Some("5000"))
    assertEquals((balance("http2"), asked("http2").size), (Some("5000"), 2))
  }

  test("a 5xx from responsible-gambling is RG_UNAVAILABLE and credits nothing") {
    scripted.failNext(503)
    val (status, body) = deposit("http3", "pay-3", 5000)
    assertEquals((status, field(body, "error")), (503, Some("RG_UNAVAILABLE")))
    assertEquals(balance("http3"), Some("0"))
  }

  test("a refusal that is an answer is final: the same deposit sent again is refused the same way and asks nothing") {
    answer("""{"decision":"over_limit","period":"daily","limit":10000,"used":8000,"remaining":2000,"captured":"refuse"}""")
    val first = deposit("http4", "pay-4", 5000)
    assertEquals((first._1, field(first._2, "error")), (409, Some("OVER_LIMIT")))
    answer("""{"decision":"allowed"}""")
    assertEquals(deposit("http4", "pay-4", 5000), first)
    assertEquals((balance("http4"), asked("http4").size), (Some("0"), 1))
  }

  // ── a deposit captured that should not be credited (034 FR-004, FR-017) ─────────────────────────

  private val overLimit = """"decision":"over_limit","period":"daily","limit":10000,"used":8000,"remaining":2000"""

  /** The cases asked for the player, once the flow's `open-case` step has run (it follows the outcome). */
  private def awaitCases(player: String, n: Int): Vector[ScriptedService.Request] = eventually(casesAsked(player), 20.seconds)(_.size >= n)

  test("over a limit on a brand that credits: credited, counted toward the limit, and one deposit_limit case asked for, naming the payment"):
    answer(s"{$overLimit,\"captured\":\"credit\"}")
    val (status, body) = deposit("cap1", "pay-c1", 3000)
    assertEquals((status, field(body, "realBalance")), (200, Some("3000")), body)
    val cases = awaitCases("cap1", 1)
    assertEquals(cases.size, 1)
    val c = cases.head.text
    Seq(""""paymentId":"pay-c1"""", """"amount":3000""", """"currency":"EUR"""", """"reason":"over_limit"""", """"credited":true""",
      """"period":"daily"""", """"limit":10000""", """"used":8000""").foreach(f => assert(c.contains(f), s"$f not in $c"))
    answer("""{"decision":"allowed"}""")
    deposit("cap1", "pay-c1b", 100): Unit
    assert(asked("cap1").last.text.contains("\"last24h\":3000"), asked("cap1").last.text)
    Thread.sleep(1500)
    assertEquals(casesAsked("cap1").size, 1, "an allowed deposit asked for a case")

  test("over a limit with no choice in the answer reads as credit"):
    answer(s"{$overLimit}")
    assertEquals(field(deposit("cap2", "pay-c2", 3000)._2, "realBalance"), Some("3000"))
    assert(awaitCases("cap2", 1).head.text.contains("\"credited\":true"))

  test("over a limit on a brand that refuses: OVER_LIMIT, no balance change, and one case asked for, not credited"):
    answer(s"{$overLimit,\"captured\":\"refuse\"}")
    val (status, body) = deposit("cap3", "pay-c3", 3000)
    assertEquals((status, field(body, "error")), (409, Some("OVER_LIMIT")), body)
    assertEquals(balance("cap3"), Some("0"))
    val c = awaitCases("cap3", 1).head.text
    assert(c.contains("\"reason\":\"over_limit\"") && c.contains("\"credited\":false"), c)

  test("a player on a break or excluded is refused whatever the brand chose, and a case is asked for"):
    Seq(("cap4", """{"decision":"cooling_off","endsAt":"2030-01-01T00:00:00Z"}""", "COOLING_OFF", "cooling_off"),
        ("cap5", """{"decision":"excluded"}""", "EXCLUDED", "excluded")).foreach { (player, json, code, reason) =>
      answer(json)
      val (status, body) = deposit(player, s"pay-$player", 3000)
      assertEquals((status, field(body, "error")), (403, Some(code)), body)
      assertEquals(balance(player), Some("0"))
      val c = awaitCases(player, 1).head.text
      assert(c.contains(s""""reason":"$reason"""") && c.contains("\"credited\":false") && c.contains(s""""paymentId":"pay-$player""""), c)
    }

  test("the case call failing is retried, and the deposit's outcome is answered meanwhile"):
    casesFailing.set(2)
    answer(s"{$overLimit,\"captured\":\"credit\"}")
    val started = System.nanoTime()
    val (status, body) = deposit("cap6", "pay-c6", 3000)
    assertEquals((status, field(body, "realBalance")), (200, Some("3000")), body)
    assert((System.nanoTime() - started).nanos < 2.seconds, "the outcome waited for the case")
    assertEquals(awaitCases("cap6", 3).size, 3)
    Thread.sleep(1500)
    assertEquals(casesAsked("cap6").size, 3, "asked again after the case was opened")

  test("a redelivered capture credits nothing more and asks for no second case"):
    answer(s"{$overLimit,\"captured\":\"credit\"}")
    val first = deposit("cap7", "pay-c7", 3000)
    awaitCases("cap7", 1): Unit
    assertEquals(deposit("cap7", "pay-c7", 3000), first)
    Thread.sleep(1500)
    assertEquals((balance("cap7"), casesAsked("cap7").size, asked("cap7").size), (Some("3000"), 1, 1))

  /** The deposit flow's state, as the wallet keeps it. */
  private def flow(player: String, paymentId: String) =
    testKit.componentClient.forWorkflow(DepositWorkflow.id(player, "EUR", paymentId))

  test("review: a case refused with 404 or 403 is logged as a warning naming the payment, the attempt and the status, and asked again until opened"):
    Seq(("cap8", 404), ("cap9", 403)).foreach { (player, status) =>
      casesFailWith = status
      casesFailing.set(1)
      answer(s"{$overLimit,\"captured\":\"credit\"}")
      assertEquals(field(deposit(player, s"pay-$player", 3000)._2, "realBalance"), Some("3000"))
      awaitCases(player, 2): Unit
      val w = warnings.filter(_.contains(s"pay-$player"))
      assert(w.exists(m => m.contains("attempt 1") && m.contains(status.toString)), s"no warning naming the payment, attempt 1 and $status: $w")
      eventually(flow(player, s"pay-$player").call(DepositWorkflow.status).invoke(), 20.seconds)(_.caseOpened): Unit
      assertEquals(flow(player, s"pay-$player").lifecycle(DepositWorkflow).invoke().status.toString, "Completed")
    }

  test("review: a throw inside open-case does not fail the flow; the case is asked for once it stops"):
    casesThrowing.set(4)
    answer(s"{$overLimit,\"captured\":\"credit\"}")
    assertEquals(field(deposit("cap10", "pay-c10", 3000)._2, "realBalance"), Some("3000"))
    awaitCases("cap10", 1): Unit
    eventually(flow("cap10", "pay-c10").call(DepositWorkflow.status).invoke(), 20.seconds)(_.caseOpened): Unit
    assertEquals(flow("cap10", "pay-c10").lifecycle(DepositWorkflow).invoke().status.toString, "Completed")

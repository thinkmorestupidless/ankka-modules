package io.eitheror.casino.pspgateway.it

import io.eitheror.casino.contract.http.Cidr

import com.thinkmorestupidless.ankka.testkit.LogCapturing
import io.eitheror.casino.pspgateway.sessions.*

import java.util.UUID
import scala.concurrent.duration.*

/** US1, FR-010 to FR-014, R8: each provider's webhook from psp-stub, verified, settled once and delivered. */
class WebhookSuite extends munit.FunSuite with LogCapturing:
  override val munitTimeout: Duration = 5.minutes

  private lazy val kit = SharedKit.kit

  override def beforeEach(context: BeforeEach): Unit =
    kit.reset()
    Provider.values.foreach(kit.credential("sb-1", _))

  /** An initiated session the stub holds open, so the test decides when its webhook goes. */
  private def held(provider: Provider): String =
    kit.psp.control(provider, "pending")
    val paymentId = UUID.randomUUID().toString
    val r         = kit.initiate(paymentId, provider)
    assertEquals(r.status, 200, r.text)
    kit.relay(paymentId).foreach(s => assert(s / 100 == 2 || s / 100 == 3, s"the relay form was refused: $s"))
    paymentId

  private def settled(paymentId: String): Outcome =
    kit.eventually(s"$paymentId settled")(kit.deposit(paymentId).outcome)

  private def deliveredTo(paymentId: String) =
    kit.eventually(s"$paymentId delivered")(Option(kit.merchant.deliveredTo(paymentId)).filter(_.nonEmpty))

  Provider.values.foreach { provider =>
    test(s"${provider.wire}: a success captures once, reaches merchant once, and the same webhook again moves nothing") {
      val paymentId = held(provider)
      val ref       = kit.stubReference(paymentId, provider)
      val (status, answer) = kit.psp.webhook(provider, ref, "outcome" -> "success")
      assertEquals(status, 200, answer.toString)
      assert(settled(paymentId).isInstanceOf[Outcome.Captured], kit.deposit(paymentId).toString)
      assertEquals(deliveredTo(paymentId).map(_.key), Vector(s"$paymentId/capture"))

      kit.psp.webhook(provider, ref, "outcome" -> "success"): Unit
      Thread.sleep(500)
      assertEquals(kit.merchant.deliveredTo(paymentId).size, 1, "a repeat settles nothing (SC-002)")
    }

    test(s"${provider.wire}: a failure is one fail call with the provider's reason") {
      val paymentId = held(provider)
      kit.psp.webhook(provider, kit.stubReference(paymentId, provider), "outcome" -> "failure"): Unit
      assert(settled(paymentId).isInstanceOf[Outcome.Failed], kit.deposit(paymentId).toString)
      val d = deliveredTo(paymentId)
      assertEquals(d.map(_.key), Vector(s"$paymentId/fail"))
      assert(d.head.body.contains("failureReason"), d.head.body)
    }
  }

  test("UNITYFINANCE: a chargeback on a captured deposit reaches merchant as dispute_opened, chargebacked as dispute_closed lost (spec 015)") {
    val paymentId = held(Provider.UnityFinance)
    val ref       = kit.stubReference(paymentId, Provider.UnityFinance)
    kit.psp.webhook(Provider.UnityFinance, ref, "outcome" -> "success"): Unit
    assertEquals(deliveredTo(paymentId).map(_.key), Vector(s"$paymentId/capture"))

    assertEquals(kit.psp.webhook(Provider.UnityFinance, ref, "outcome" -> "disputed")._1, 200)
    kit.psp.webhook(Provider.UnityFinance, ref, "outcome" -> "disputed"): Unit
    assertEquals(kit.psp.webhook(Provider.UnityFinance, ref, "outcome" -> "reversed")._1, 200)
    val disputes = kit.eventually(s"$paymentId disputes delivered")(
      Option(kit.merchant.deliveredTo(paymentId).filter(_.key.endsWith("/dispute"))).filter(_.size >= 2))
    Thread.sleep(500)
    assertEquals(kit.merchant.deliveredTo(paymentId).map(_.key),
      Vector(s"$paymentId/capture", s"$paymentId/dispute", s"$paymentId/dispute"), "a repeated chargeback is reported once")
    val opened = io.eitheror.casino.pspgateway.Json.parse(disputes(0).body).get
    val closed = io.eitheror.casino.pspgateway.Json.parse(disputes(1).body).get
    def text(n: com.fasterxml.jackson.databind.JsonNode, f: String) = io.eitheror.casino.pspgateway.Json.text(n)(f)
    assertEquals((text(opened, "outcome"), text(opened, "currency"), opened.get("amount").asLong), (Some("dispute_opened"), Some("EUR"), 2500L))
    assertEquals((text(closed, "outcome"), text(closed, "disputeOutcome")), (Some("dispute_closed"), Some("lost")))
    assertEquals(kit.deposit(paymentId).disputes.map(_.delivery.word), Vector("Delivered", "Delivered"))
  }

  test("UNITYFINANCE: a chargeback on a deposit that was not captured reports nothing") {
    val paymentId = held(Provider.UnityFinance)
    val ref       = kit.stubReference(paymentId, Provider.UnityFinance)
    kit.psp.webhook(Provider.UnityFinance, ref, "outcome" -> "failure"): Unit
    assertEquals(deliveredTo(paymentId).map(_.key), Vector(s"$paymentId/fail"))
    assertEquals(kit.psp.webhook(Provider.UnityFinance, ref, "outcome" -> "disputed")._1, 200)
    Thread.sleep(500)
    assertEquals(kit.merchant.deliveredTo(paymentId).map(_.key), Vector(s"$paymentId/fail"))
    assert(kit.deposit(paymentId).disputes.isEmpty)
  }

  test("an open status leaves the session initiated and merchant uncalled") {
    val paymentId = held(Provider.Digitarium)
    kit.psp.webhook(Provider.Digitarium, paymentId, "outcome" -> "pending"): Unit
    Thread.sleep(500)
    assertEquals(kit.deposit(paymentId).stage, Stage.Initiated)
    assert(kit.merchant.deliveredTo(paymentId).isEmpty)
  }

  Seq(Provider.BounceMoney, Provider.Digitarium).foreach { provider =>
    test(s"${provider.wire}: an unsigned webhook is 400 and settles nothing") {
      val paymentId        = held(provider)
      val (status, answer) = kit.psp.webhook(provider, paymentId, "outcome" -> "unsigned")
      assertEquals(status, 400, answer.toString)
      Thread.sleep(300)
      assertEquals(kit.deposit(paymentId).stage, Stage.Initiated)
    }
  }

  test("a credential that cannot be read is 502 for BounceMoney and acknowledged for DreamzPay, and settles nothing") {
    val bm = held(Provider.BounceMoney)
    val dz = held(Provider.DreamzPay)
    kit.merchant.removeCredential("sb-1", Provider.BounceMoney.wire)
    kit.merchant.removeCredential("sb-1", Provider.DreamzPay.wire)
    assertEquals(kit.psp.webhook(Provider.BounceMoney, bm, "outcome" -> "success")._1, 502)
    assertEquals(kit.psp.webhook(Provider.DreamzPay, dz, "outcome" -> "success")._1, 200)
    assertEquals((kit.deposit(bm).stage, kit.deposit(dz).stage), (Stage.Initiated, Stage.Initiated))
  }

  test("a webhook for a reference the gateway never saw is acknowledged, and nothing is delivered") {
    val r = kit.request("POST", "/v1/webhooks/digitarium", Some("""{"referenceId":"nobody","state":"COMPLETED"}"""), kit.asProvider)
    assert(r.status / 100 == 2 || r.status == 400, s"${r.status} ${r.text}")
    assert(kit.merchant.delivered.isEmpty)
  }

  // ── spec 034 FR-003, FR-013: Gigadat's webhook as Gigadat sends it, and its source addresses ─────

  /** Gigadat's CPI notice for a 25.00 CAD deposit, its reference as `transaction`, sent through the edge as `forwarded`. */
  private def gigadat(paymentId: String, forwarded: Option[String]): Reply =
    val body = """[{"key":"type","value":"CPI"},{"key":"amount","value":"25"},{"key":"rcode","value":"100"},""" +
      s"""{"key":"cookie","value":"c-1"},{"key":"transactionId","value":"$paymentId"}]"""
    kit.request("POST", s"/v1/webhooks/gigadat?transaction=$paymentId&status=STATUS_SUCCESS", Some(body),
      kit.asProvider ++ forwarded.map("X-Forwarded-For" -> _))

  private def sources(list: String): Unit =
    kit.gigadatSources = Some(Cidr.parseList(list).fold(e => fail(e), identity))

  /** What the service logged since the appender was attached. */
  private lazy val logged =
    val a = ch.qos.logback.core.read.ListAppender[ch.qos.logback.classic.spi.ILoggingEvent]()
    a.setContext(org.slf4j.LoggerFactory.getILoggerFactory.asInstanceOf[ch.qos.logback.classic.LoggerContext])
    a.start()
    gatewayLogger.addAppender(a)
    attached = true
    a
  private def gatewayLogger = org.slf4j.LoggerFactory.getLogger("io.eitheror.casino.pspgateway").asInstanceOf[ch.qos.logback.classic.Logger]
  @volatile private var attached = false
  override def afterAll(): Unit =
    if attached then gatewayLogger.detachAppender(logged): Unit
    super.afterAll()
  private def logs: Vector[String] =
    import scala.jdk.CollectionConverters.*
    logged.list.asScala.toVector.map(_.getFormattedMessage)

  private def untouched(paymentId: String): Unit =
    Thread.sleep(500)
    assertEquals(kit.deposit(paymentId).stage, Stage.Initiated)
    assert(kit.merchant.deliveredTo(paymentId).isEmpty, kit.merchant.deliveredTo(paymentId))

  test("spec 034: GIGADAT's webhook naming its reference as `transaction` captures the deposit") {
    val paymentId = held(Provider.Gigadat)
    val r         = gigadat(paymentId, Some("198.51.100.9"))
    assertEquals(r.status, 200, r.text)
    assert(settled(paymentId).isInstanceOf[Outcome.Captured], kit.deposit(paymentId).toString)
    assertEquals(deliveredTo(paymentId).map(_.key), Vector(s"$paymentId/capture"))
  }

  test("spec 034: GIGADAT's webhook from outside the configured source addresses is 403 forbidden, logged, and moves nothing") {
    val paymentId = held(Provider.Gigadat)
    sources("203.0.113.0/24, 2001:db8::/32")
    logged.list.clear()
    val r = gigadat(paymentId, Some("198.51.100.9"))
    assertEquals((r.status, r.text.trim), (403, "forbidden"), r.text)
    untouched(paymentId)
    assert(logs.exists(l => l.contains("198.51.100.9") && l.contains("forbidden")), logs.mkString("\n"))
  }

  test("spec 034: GIGADAT's source is the last forwarded entry: a first entry inside the list written by the sender is refused") {
    val paymentId = held(Provider.Gigadat)
    sources("203.0.113.0/24")
    assertEquals(gigadat(paymentId, Some("203.0.113.5, 198.51.100.9")).status, 403)
    untouched(paymentId)
  }

  test("spec 034: GIGADAT's webhook whose sender's address cannot be read is refused when addresses are configured") {
    val paymentId = held(Provider.Gigadat)
    sources("203.0.113.0/24")
    assertEquals(gigadat(paymentId, None).status, 403)
    untouched(paymentId)
  }

  test("spec 034: GIGADAT's webhook from inside the configured source addresses is applied") {
    val paymentId = held(Provider.Gigadat)
    sources("203.0.113.0/24, 2001:db8::/32")
    assertEquals(gigadat(paymentId, Some("198.51.100.9, 203.0.113.5")).status, 200)
    assert(settled(paymentId).isInstanceOf[Outcome.Captured], kit.deposit(paymentId).toString)
    assertEquals(deliveredTo(paymentId).map(_.key), Vector(s"$paymentId/capture"))
  }

  test("spec 034: GIGADAT's webhook with no source addresses configured is applied from any address") {
    val paymentId = held(Provider.Gigadat)
    sources("")
    assertEquals(gigadat(paymentId, Some("198.51.100.9")).status, 200)
    assert(settled(paymentId).isInstanceOf[Outcome.Captured], kit.deposit(paymentId).toString)
  }

  test("spec 034: the source check is GIGADAT's alone: another provider's webhook from outside the list is applied") {
    val paymentId = held(Provider.UnityFinance)
    sources("203.0.113.0/24")
    val (status, answer) = kit.psp.webhook(Provider.UnityFinance, paymentId, "outcome" -> "success")
    assertEquals(status, 200, answer.toString)
    assert(settled(paymentId).isInstanceOf[Outcome.Captured], kit.deposit(paymentId).toString)
  }


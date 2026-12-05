package io.eitheror.casino.merchant.payments

import com.thinkmorestupidless.ankka.testkit.{EventSourcedTestKit, LogCapturing}
import java.time.Instant

/** FR-016, FR-017, FR-019, FR-025, FR-026 at the payment. */
class PaymentSuite extends munit.FunSuite with LogCapturing:

  private val at = Instant.parse("2026-10-12T10:00:00Z")
  private val opened = Opened("sb-1", Some("acme"), "acme:p1", "p1", 10000, "EUR", "DREAMZPAY", "VISA", "main", "tx-1", "psp-1",
    "https://gw/pay", None, at, at.plusSeconds(1800))

  private def initiated =
    val kit = EventSourcedTestKit.of(Payment, "pay-1")
    kit.call(Payment.initiate)(Open(opened, Status.AwaitingRedirect)): Unit
    kit

  test("the initiate records the payment once; the step running again records nothing more") {
    val kit = initiated
    assertEquals(kit.currentState.status, Status.AwaitingRedirect)
    assert(!kit.call(Payment.initiate)(Open(opened, Status.AwaitingRedirect)).persisted)
  }

  test("a capture is recorded with what is credited; a command after a capture records nothing (FR-019)") {
    val kit = initiated
    kit.call(Payment.capture)(RecordCapture(None, 10000, at)): Unit
    assertEquals(kit.currentState.status, Status.Captured)
    assert(!kit.call(Payment.capture)(RecordCapture(None, 10000, at)).persisted)
    assert(!kit.call(Payment.fail)(RecordFailure(Some("late"), "x", None, at)).persisted)
    assert(!kit.call(Payment.expire)(At(at)).persisted)
    assert(!kit.call(Payment.abandon)(At(at)).persisted)
    assertEquals((kit.currentState.failureCode, kit.currentState.supersededStatus, kit.currentState.abandonedAt), (None, None, None))
  }

  test("a failure or an expiry after a failure or an expiry records nothing: only a capture supersedes (spec 034 FR-002)") {
    val kit = initiated
    kit.call(Payment.fail)(RecordFailure(Some("05"), "Do not honour", None, at)): Unit
    assert(!kit.call(Payment.fail)(RecordFailure(Some("late"), "x", None, at)).persisted)
    assert(!kit.call(Payment.expire)(At(at)).persisted)
    assert(!kit.call(Payment.abandon)(At(at)).persisted)
    assertEquals((kit.currentState.status, kit.currentState.failureCode), (Status.Failed, Some("05")))
  }

  test("an abandon marks the open payment once and leaves it open (spec 034 FR-001)") {
    val kit = initiated
    assert(kit.call(Payment.abandon)(At(at)).persisted)
    assert(!kit.call(Payment.abandon)(At(at.plusSeconds(5))).persisted, "a repeat records nothing")
    val s = kit.currentState
    assertEquals((s.status, s.abandonedAt, s.failureCode, s.failureReason), (Status.AwaitingRedirect, Some(at), None, None))
    assertEquals(PaymentRead.json(s, at).get("abandonedAt").asText, at.toString)
    kit.call(Payment.expire)(At(at.plusSeconds(1800))): Unit
    assertEquals((kit.currentState.status, kit.currentState.failureReason), (Status.Expired, Some("Payment not completed")))
  }

  test("a capture for an abandoned payment captures it, keeping when it was abandoned (spec 034 FR-002)") {
    val kit = initiated
    kit.call(Payment.abandon)(At(at)): Unit
    assert(kit.call(Payment.capture)(RecordCapture(None, 10000, at.plusSeconds(60))).persisted)
    assertEquals((kit.currentState.status, kit.currentState.abandonedAt, kit.currentState.supersededStatus), (Status.Captured, Some(at), None))
  }

  test("a capture for a failed payment supersedes the failure: its status, code, reason and time move aside (spec 034 FR-002)") {
    val kit = initiated
    kit.call(Payment.fail)(RecordFailure(Some("05"), "Do not honour", None, at)): Unit
    assert(kit.call(Payment.capture)(RecordCapture(None, 10000, at.plusSeconds(60))).persisted)
    val s = kit.currentState
    assertEquals((s.status, s.failureCode, s.failureReason, s.failedAt), (Status.Captured, None, None, None))
    assertEquals((s.supersededStatus, s.supersededFailureCode, s.supersededFailureReason, s.supersededAt),
      (Some(Status.Failed), Some("05"), Some("Do not honour"), Some(at)))
    assert(!kit.call(Payment.capture)(RecordCapture(None, 10000, at.plusSeconds(90))).persisted, "a second capture is a repeat")
    assert(!kit.call(Payment.fail)(RecordFailure(Some("late"), "x", None, at.plusSeconds(90))).persisted, "a failure after it changes nothing")
    val read = PaymentRead.json(kit.currentState, at.plusSeconds(120))
    assertEquals((read.get("status").asText, read.get("supersededStatus").asText, read.get("supersededFailureCode").asText,
      read.get("supersededFailureReason").asText, read.has("failureCode")), ("COMPLETED", "failed", "05", "Do not honour", false))
  }

  test("a capture for an expired payment supersedes the expiry (spec 034 FR-002)") {
    val kit = initiated
    kit.call(Payment.expire)(At(at)): Unit
    kit.call(Payment.capture)(RecordCapture(None, 10000, at.plusSeconds(60))): Unit
    val s = kit.currentState
    assertEquals((s.status, s.failureReason, s.expiredAt), (Status.Captured, None, None))
    assertEquals((s.supersededStatus, s.supersededFailureCode, s.supersededFailureReason, s.supersededAt),
      (Some(Status.Expired), None, Some("Payment not completed"), Some(at)))
  }

  test("a capture for a charged-back payment supersedes nothing (spec 034 FR-002)") {
    val kit = initiated
    kit.call(Payment.capture)(RecordCapture(None, 10000, at)): Unit
    kit.call(Payment.disputeOpened)(RecordDisputeOpened(10000, "EUR", Some("chargeback"), at)): Unit
    kit.call(Payment.disputeClosed)(RecordDisputeClosed("lost", None, None, at)): Unit
    assert(!kit.call(Payment.capture)(RecordCapture(None, 10000, at.plusSeconds(60))).persisted)
    assertEquals(kit.currentState.supersededStatus, None)
  }

  test("the payments view's row of a failed payment a capture supersedes is captured with no failure (spec 034 FR-002)") {
    val events = Vector(PaymentEvent.Initiated(opened, Status.AwaitingRedirect), PaymentEvent.Failed(Some("05"), "Do not honour", None, at),
      PaymentEvent.Captured(None, 10000, at.plusSeconds(60)))
    val row = events.foldLeft(Option.empty[PaymentRow])((r, e) => PaymentsView.next(r, "pay-1", e)).get
    assertEquals((row.status, row.failureCode, row.failureReason, row.uncredited), (Status.Captured, None, None, true))
    assertEquals(PaymentsView.next(Some(row), "pay-1", PaymentEvent.Abandoned(at)), Some(row), "an abandon leaves the row as it is")
  }

  test("an old journal, written before spec 034, reads unchanged: a state with none of the new fields, and an abandon recorded as a failure") {
    val state = PaymentCodecs.given_Serializer_PaymentState
    val old   = state.fromBytes("""{"paymentId":"pay-old","status":"failed","failureCode":"player_abandoned","failureReason":"Payment not completed","failedAt":"2026-10-12T10:00:00Z"}""".getBytes("UTF-8"))
    assertEquals(old, PaymentState("pay-old", status = Status.Failed, failureCode = Some("player_abandoned"), failureReason = Some("Payment not completed"),
      failedAt = Some(at)))
    val events = PaymentCodecs.given_Serializer_PaymentEvent
    val failed = events.fromBytes("""{"type":"Failed","code":"player_abandoned","reason":"Payment not completed","at":"2026-10-12T10:00:00Z"}""".getBytes("UTF-8"))
    assertEquals(failed, PaymentEvent.Failed(Some("player_abandoned"), "Payment not completed", None, at))
    val folded = Payment.fold(Payment.fold(PaymentState("pay-old"), PaymentEvent.Initiated(opened, Status.AwaitingRedirect)), failed)
    assertEquals((folded.status, folded.failureCode, folded.abandonedAt, folded.supersededStatus), (Status.Failed, Some("player_abandoned"), None, None))
    assertEquals(events.fromBytes(events.toBytes(PaymentEvent.Abandoned(at))), PaymentEvent.Abandoned(at))
  }

  test("a captured deposit the brand's wallet refused finally reads credit refused with the wallet's code, and not once retried (spec 034 FR-004)") {
    val kit = initiated
    kit.call(Payment.capture)(RecordCapture(None, 10000, at)): Unit
    assert(!PaymentRead.json(kit.currentState, at).has("credit"), "pending is not said")
    kit.call(Payment.creditRefused)(RecordCreditRefused("OVER_LIMIT", "over", Map.empty, at)): Unit
    val read = PaymentRead.json(kit.currentState, at)
    assertEquals((read.get("status").asText, read.get("credit").asText, read.get("creditReason").asText), ("COMPLETED", "refused", "OVER_LIMIT"))
    kit.call(Payment.creditRetried)(RecordRetry("op-1", at)): Unit
    kit.call(Payment.credited)(RecordCredited(Some("txn"), at)): Unit
    val credited = PaymentRead.json(kit.currentState, at)
    assertEquals((credited.has("credit"), credited.has("creditReason")), (false, false))
  }

  test("a dispute is recorded on a captured payment, opened and closed once each, and leaves its status as it was (spec 015)") {
    val kit = initiated
    kit.call(Payment.capture)(RecordCapture(None, 10000, at)): Unit
    assert(kit.call(Payment.disputeOpened)(RecordDisputeOpened(10000, "EUR", Some("fraud"), at)).persisted)
    assert(!kit.call(Payment.disputeOpened)(RecordDisputeOpened(10000, "EUR", Some("fraud"), at)).persisted)
    assert(kit.call(Payment.disputeClosed)(RecordDisputeClosed("lost", None, None, at.plusSeconds(60))).persisted)
    assert(!kit.call(Payment.disputeClosed)(RecordDisputeClosed("won", None, None, at.plusSeconds(90))).persisted)
    assertEquals(kit.currentState.status, Status.Captured)
    assertEquals(kit.currentState.dispute,
      Some(Dispute(Some(10000L), Some("EUR"), Some("fraud"), Some(at), Some("lost"), Some(at.plusSeconds(60)))))
  }

  test("a dispute closed with no opening on record keeps the amount and currency the close names") {
    val kit = initiated
    kit.call(Payment.disputeClosed)(RecordDisputeClosed("won", Some(2500), Some("EUR"), at)): Unit
    assertEquals(kit.currentState.dispute.map(d => (d.amount, d.currency, d.outcome, d.openedAt)), Some((Some(2500L), Some("EUR"), Some("won"), None)))
  }

  test("an underpayment keeps the invoiced amount on record and reads the valuation as the amount (FR-026)") {
    val kit = initiated
    val v   = Some(Variance(Variance.Underpayment, Some("0.0012"), Some("80.00"), Some("EUR")))
    kit.call(Payment.capture)(RecordCapture(v, 8000, at)): Unit
    assertEquals((kit.currentState.originalAmount, kit.currentState.amount), (Some(10000L), 8000L))
  }

  test("a failure records the provider's code and reason; an expiry the default reason") {
    val kit = initiated
    kit.call(Payment.fail)(RecordFailure(Some("05"), "Do not honour", None, at)): Unit
    assertEquals((kit.currentState.failureCode, kit.currentState.failureReason), (Some("05"), Some("Do not honour")))
    val k2 = EventSourcedTestKit.of(Payment, "pay-2")
    k2.call(Payment.initiate)(Open(opened, Status.AwaitingRedirect)): Unit
    k2.call(Payment.expire)(At(at)): Unit
    assertEquals((k2.currentState.status, k2.currentState.failureReason), (Status.Expired, Some("Payment not completed")))
  }

  test("the credit's attempts, a final refusal and an operator's retry are recorded") {
    val kit = initiated
    kit.call(Payment.capture)(RecordCapture(None, 10000, at)): Unit
    kit.call(Payment.creditAttempted)(RecordAttempt("503 OUTCOME_PENDING", at)): Unit
    kit.call(Payment.creditRefused)(RecordCreditRefused("OVER_LIMIT", "over", Map("remaining" -> "1500"), at)): Unit
    assertEquals(kit.currentState.credit.map(c => (c.status, c.attempts, c.details)), Some((CreditState.Refused, 2, Map("remaining" -> "1500"))))
    kit.call(Payment.creditRetried)(RecordRetry("op-1", at)): Unit
    kit.call(Payment.credited)(RecordCredited(Some("txn"), at)): Unit
    assertEquals(kit.currentState.credit.map(_.status), Some(CreditState.Credited))
  }

  test("a payment past its deadline with no outcome reads as expired before any timer fires (FR-017)") {
    val s = initiated.currentState
    assert(!s.lazilyExpired(at.plusSeconds(1799)))
    assert(s.lazilyExpired(at.plusSeconds(1800)))
    val read = PaymentRead.json(s, at.plusSeconds(1801))
    assertEquals((read.get("status").asText, read.get("failureReason").asText), ("EXPIRED", "Payment not completed"))
    assertEquals((read.get("amount").asText, read.get("amountCents").asLong), ("100.00", 10000L))
  }

package io.eitheror.casino.rg.features

import io.eitheror.casino.rg.Json.*
import io.eitheror.casino.rg.it.{Callers, Reply}
import io.eitheror.casino.rg.it.Callers.Read

import java.time.{Duration, Instant}

/**
 * features/responsible-gambling/deposits.feature (US2, FR-007, FR-011). The deposit itself is the wallet's
 * (002): "no balance changes", "nothing is credited" and "recorded captured" are asserted here on the answer
 * the wallet reads, through its own decoder ([[Callers.wallet]]), and are 002's scenarios to hold end to end.
 */
class DepositsFeatures extends RgFeatures("deposits.feature"):

  private var used24 = 0L
  private var until: Instant = Instant.EPOCH
  private var answers: Vector[Reply] = Vector.empty
  private var walletRead: Read = Read.Allowed

  // ── a captured deposit, as the wallet's deposit flow takes it (034 FR-004, FR-017) ──────────────
  // The wallet's flow is emulated through its decoder: it credits what `Callers.wallet` reads as credited
  // and asks for the case `Callers.walletCase` names. The wallet's own flow (one credit per payment, the
  // case asked once, retried) is held in its `it/ResponsibleGamblingItSuite`.
  private var paymentId              = ""
  private var capturedAmount         = 0L
  private var credits                = 0
  private var caseReplies: Vector[Reply] = Vector.empty

  private def openDepositCase(reason: String, credited: Boolean): Reply =
    val figures: Seq[(String, Any)] =
      if reason == "over_limit" then Seq("period" -> last.str("period"), "limit" -> last.json.long("limit"), "used" -> last.json.long("used"))
      else Seq.empty
    kit.json("POST", kit.servicePath("/deposit-cases"), json((Seq("playerId" -> player, "paymentId" -> paymentId, "currency" -> currency,
      "amount" -> capturedAmount, "reason" -> reason, "credited" -> credited) ++ figures)*), kit.asService("wallet"))

  private def askForCase(): Unit =
    Callers.walletCase(walletRead).foreach { (reason, credited) =>
      val r = openDepositCase(reason, credited)
      assertEquals(r.status, 200, r.text)
      caseReplies = caseReplies :+ r
    }

  private def arriveCaptured(amount: Long): Unit =
    paymentId = s"pay-${java.util.UUID.randomUUID()}"
    capturedAmount = amount
    last = mayDeposit(amount, used24, used24, used24)
    walletRead = Callers.wallet(Some(last))
    if walletRead == Read.Allowed || walletRead == Read.CreditedOverLimit then credits += 1
    askForCase()

  /** The same payment again: the wallet's flow answers its first outcome and credits nothing; its case step may run again. */
  private def arriveAgain(): Unit = askForCase()

  private def depositCases: Vector[com.fasterxml.jackson.databind.JsonNode] =
    full().objects("cases").filter(_.text("paymentId").contains(paymentId))

  private def theCase(caseType: Option[String]): com.fasterxml.jackson.databind.JsonNode =
    val cs = depositCases
    assertEquals(cs.size, 1, cs.toString)
    val c = cs.head
    caseType.foreach(t => assertEquals(c.text("caseType"), Some(t), c.toString))
    assertEquals((c.text("trigger"), c.text("status"), c.text("closesAt")), (Some("system"), Some("open"), None), c.toString)
    assertEquals((c.text("paymentId"), c.long("amount"), c.text("currency")), (Some(paymentId), Some(capturedAmount), Some(currency)), c.toString)
    c

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    used24 = 0L; paymentId = ""; capturedAmount = 0L; credits = 0; caseReplies = Vector.empty

  Given("a brand that credits a deposit captured over a limit") { () =>
    assertEquals(changeSettings("capturedOverLimit" -> "credit").status, 200)
  }

  Given("a brand that refuses a deposit captured over a limit") { () =>
    val r = changeSettings("capturedOverLimit" -> "refuse")
    assertEquals((r.status, r.str("capturedOverLimit")), (200, "refuse"), r.text)
  }

  /** The brand's settings are one entity the scenarios share; each starts from `credit`, the unwritten default (`PublishersSuite`). */
  Given("a brand that has not chosen what to do with a deposit captured over a limit") { () =>
    assertEquals(kit.request("GET", kit.operatorPath("/settings"), None, kit.asOperator()).str("capturedOverLimit"), "credit")
  }

  When("a captured deposit of {string} arrives") { (amount: String) => arriveCaptured(minor(amount)) }

  When("a captured deposit arrives") { () => arriveCaptured(3000L) }

  Then("the deposit is credited") { () =>
    assertEquals(walletRead, Read.CreditedOverLimit)
    assertEquals(credits, 1)
  }

  Then("a case of type {string} is opened by the system, naming the payment, the amount and the limit") { (t: String) =>
    val c = theCase(Some(t))
    assertEquals((c.long("limitValue"), c.text("period")), (limitValue(status(), "DEPOSIT_DAILY"), Some("daily")), c.toString)
    assertEquals(c.bool("credited"), Some(walletRead == Read.CreditedOverLimit), c.toString)
  }

  Then("a case of type {string} is opened by the system") { (t: String) => theCase(Some(t)): Unit }

  Given("a captured deposit over the deposit limit that opened a case") { () =>
    putLimit("DEPOSIT_DAILY", "10000"): Unit
    used24 = 8000L
    arriveCaptured(3000L)
    theCase(Some("deposit_limit")): Unit
  }

  Then("nothing more is credited") { () => assertEquals(credits, 1) }

  Then("no second case is opened") { () =>
    theCase(Some("deposit_limit")): Unit
    assertEquals(caseReplies.size, 2, "the repeat did not ask again")
    assertEquals(caseReplies.map(_.str("caseId")).distinct.size, 1, caseReplies.map(_.text).toString)
  }

  Given("the player is on a break") { () =>
    assertEquals(setBreak(kit.now().plus(Duration.ofDays(1)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)).status, 200)
  }

  Then("a case is opened by the system, naming the payment and the amount") { () =>
    val c = theCase(Some("deposit_refused"))
    assertEquals(c.bool("credited"), Some(false), c.toString)
  }

  Given("a daily deposit limit of {string} and {string} deposited in the last {string} hours") { (v: String, used: String, hours: String) =>
    assertEquals(hours, "24")
    putLimit("DEPOSIT_DAILY", minor(v).toString): Unit
    used24 = minor(used)
  }

  When("a deposit of {string} arrives") { (amount: String) => last = mayDeposit(minor(amount), used24, used24, used24) }

  Then("it is refused as over the limit, naming the daily deposit limit, {string} used and {string} remaining") { (used: String, rem: String) =>
    val a = last.json
    assertEquals((a.text("decision"), a.text("period"), a.long("used"), a.long("remaining")),
      (Some("over_limit"), Some("daily"), Some(minor(used)), Some(minor(rem))))
    assertEquals(a.long("limit"), limitValue(status(), "DEPOSIT_DAILY"))
  }

  /**
   * A deposit that "arrives" uncaptured is the player's, asked before the provider (`players`' check): refused,
   * nothing reaches the provider. A captured one is the wallet's: refused, its flow credits nothing.
   */
  Then("no balance changes") { () =>
    if paymentId.isEmpty then assertEquals(Callers.playersDeposit(Some(last)), Read.Refused("over_limit"))
    else
      assert(walletRead.isInstanceOf[Read.Refused], walletRead.toString)
      assertEquals(credits, 0)
  }

  Then("it is accepted") { () => assertEquals(last.str("decision"), "allowed", last.text) }

  Then("it is refused") { () => assertEquals(last.str("decision"), "over_limit", last.text) }

  Given("a daily deposit limit of {string}, a weekly deposit limit of {string} and a monthly deposit limit of {string}") {
    (d: String, w: String, m: String) =>
      putLimit("DEPOSIT_DAILY", minor(d).toString): Unit
      putLimit("DEPOSIT_WEEKLY", minor(w).toString): Unit
      putLimit("DEPOSIT_MONTHLY", minor(m).toString): Unit
  }

  When("a deposit would pass any of the three") { () =>
    answers = Vector(
      mayDeposit(50_100),                           // passes all three
      mayDeposit(5_000, last7d = 26_000, last30d = 26_000), // within the day, past the week and not the month
      mayDeposit(5_000, last30d = 46_000)           // past the month only
    )
  }

  Then("it is refused naming the first limit it would pass, in that order") { () =>
    assertEquals(answers.map(a => (a.str("decision"), a.str("period"))),
      Vector(("over_limit", "daily"), ("over_limit", "weekly"), ("over_limit", "monthly")))
  }

  Given("the player is on a break until tomorrow") { () =>
    until = kit.now().plus(Duration.ofDays(1)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
    assertEquals(setBreak(until).status, 200)
  }

  When("any deposit arrives") { () => last = mayDeposit(1) }

  Then("it is refused as cooling off, naming the end of the break") { () =>
    assertEquals(last.str("decision"), "cooling_off")
    assertEquals(Instant.parse(last.str("endsAt")), until)
  }

  Given("the player is self-excluded") { () => assertEquals(excludePermanently().status, 200) }

  Then("it is refused as excluded") { () => assertEquals(last.str("decision"), "excluded") }

  Given("the player's break ended an hour ago") { () =>
    assertEquals(setBreak(kit.now().plus(Duration.ofHours(2))).status, 200)
    kit.advance(Duration.ofHours(3))
  }

  When("a deposit arrives") { () => last = mayDeposit(10_000) }

  Then("the break does not refuse it") { () => assertEquals(last.str("decision"), "allowed", last.text) }

  // ── unreachable: the wallet's rule (002 FR-022), held here through its decoder ──────────────────

  Given("responsible gambling cannot be reached") { () => () }

  When("the wallet asks it about a deposit") { () => walletRead = Callers.wallet(None) }

  Then("the wallet refuses the deposit as unavailable") { () => assert(walletRead.isInstanceOf[Read.Unavailable], walletRead.toString) }

  Then("nothing is credited") { () => assertNotEquals(walletRead, Read.Allowed) }

  Given("a deposit the wallet refused as unavailable") { () =>
    walletRead = Callers.wallet(None)
    assert(walletRead.isInstanceOf[Read.Unavailable])
  }

  Given("responsible gambling can be reached again") { () => () }

  When("the same deposit arrives again") { () => if paymentId.isEmpty then last = mayDeposit(10_000) else arriveAgain() }

  Then("the wallet asks responsible gambling about it again") { () => walletRead = Callers.wallet(Some(last)) }

  Then("the deposit is credited once") { () => assertEquals(walletRead, Read.Allowed) }

  // ── a refusal for a limit, as the cashier passes it on (players' and the wallet's) ───────────────

  Given("a deposit refused for a deposit limit") { () =>
    putLimit("DEPOSIT_DAILY", "10000"): Unit
    last = mayDeposit(10_001)
  }

  When("the cashier learns of it") { () => walletRead = Callers.playersDeposit(Some(last)) }

  Then("the payment is recorded captured and not credited, with the reason") { () =>
    assertEquals(walletRead, Read.Refused("over_limit"))
    assertEquals(Callers.wallet(Some(last)), Read.Refused("over_limit"))
  }

  Then("the player is told the remaining allowance in their currency") { () =>
    assertEquals((last.json.long("remaining"), last.json.text("period")), (Some(10_000L), Some("daily")))
  }

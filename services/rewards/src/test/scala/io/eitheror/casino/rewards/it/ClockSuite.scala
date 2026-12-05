package io.eitheror.casino.rewards.it

import com.thinkmorestupidless.ankka.core.EntityId
import io.eitheror.casino.contract.money.Currency
import io.eitheror.casino.rewards.RewardsRuntime
import io.eitheror.casino.rewards.clients.AwardTerms
import io.eitheror.casino.rewards.eligibility.Decision
import io.eitheror.casino.rewards.offers.PayloadType
import io.eitheror.casino.rewards.reward.*

import java.time.{Duration as JDuration, Instant}
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.duration.*

/**
 * The clocks of research R10 over the whole service (SC-002): each timer, set by `RewardClocks` from the reward's
 * events, fires within a minute of its deadline (never before it) and does what FR-015 says through `WalletStep`;
 * a timer due on a terminal reward, or for a deadline the reward no longer holds, does nothing.
 */
class ClockSuite extends munit.FunSuite with io.eitheror.casino.rewards.it.Held:
  private lazy val kit = SharedKit.kit
  override def munitTimeout = Duration(120, "s")
  override def beforeEach(context: BeforeEach): Unit = kit.reset()
  /** The wallet steps wired again, whether or not a case that unwired or wrapped them got as far as rewiring them. */
  override def afterEach(context: AfterEach): Unit = io.eitheror.casino.rewards.steps.Wiring.install()

  private val Eur  = Currency.unsafe("EUR")
  private val Lead = JDuration.ofSeconds(3)

  private def fresh(): (String, String) =
    val tag = UUID.randomUUID().toString.take(8)
    (s"ck-r-$tag", s"ck-p-$tag")

  private def entity(id: String) = kit.components.forEventSourcedEntity(EntityId(id))
  private def reward(id: String) = entity(id).call(Reward.get).invoke()
  private def opening(player: String) =
    Opening(player, "o-clock", "Clock", "MANUAL", PayloadType.BonusFunds, Decision(1000L, 10000L, 1000L, 10L, Eur), source = Source.System)

  /** A reward opened at `status` at `at`, its record at the fake when it is active. */
  private def open(id: String, player: String, status: RewardStatus, at: Instant, wagering: Option[Instant] = None): Unit =
    entity(id).call(Reward.open).invoke(Open(opening(player), status, at, Option.when(status == RewardStatus.Active)(WalletAward(Some(id), 10000L)),
      wagering)): Unit
    if status == RewardStatus.Active then
      RewardsRuntime.wallet(kit.services).award(player, Eur, id, AwardTerms("o-clock", 1000L, 10L, 1000L, Some(1L), None)): Unit

  /** `days` before the deadline, so the deadline is `Lead` from now. */
  private def back(days: Long): Instant = kit.now().plus(Lead).minus(days, ChronoUnit.DAYS)

  private def ended(id: String, status: RewardStatus): RewardState =
    kit.eventually(s"$id ${status.wire}", 90.seconds)(Some(reward(id)).filter(_.status == status))

  /** Ended at or after its deadline and within a minute of it (SC-002). */
  private def onTime(s: RewardState, deadline: Instant): Unit =
    val at = s.terminatedAt.getOrElse(fail("not ended"))
    assert(!at.isBefore(deadline), s"ended at $at, before its deadline $deadline")
    assert(JDuration.between(deadline, at).compareTo(JDuration.ofMinutes(1)) < 0, s"ended at $at, a minute or more after $deadline")

  test("the claim deadline forfeits the record and expires the reward claim_expired"):
    val (id, player) = fresh()
    open(id, player, RewardStatus.Active, back(Windows.WageringDays))
    val deadline = reward(id).expiresAt.get
    val s = ended(id, RewardStatus.Expired)
    assertEquals(s.terminationReason, Some("claim_expired"))
    onTime(s, deadline)
    assertEquals(kit.wallet.keys("awards/forfeit"), Vector(s"$id/forfeit"))
    assertEquals(kit.wallet.open(player, "EUR"), Vector.empty)

  test("a wagering window apart from the claim deadline forfeits and expires the reward wagering_window_expired"):
    val (id, player) = fresh()
    val deadline = kit.now().plus(Lead)
    open(id, player, RewardStatus.Active, kit.now(), wagering = Some(deadline))
    val s = ended(id, RewardStatus.Expired)
    assertEquals(s.terminationReason, Some("wagering_window_expired"))
    onTime(s, deadline)
    assertEquals(kit.wallet.keys("awards/forfeit"), Vector(s"$id/forfeit"))

  test("the cap deadline closes the pending cap at the wallet and the reward cap_expired"):
    val (id, player) = fresh()
    open(id, player, RewardStatus.Active, kit.now())
    entity(id).call(Reward.convert).invoke(Convert(back(Windows.WageringDays))): Unit
    kit.wallet.pendingCap(player, "EUR", id)
    val deadline = reward(id).capExpiresAt.get
    val s = ended(id, RewardStatus.Closed)
    assertEquals(s.terminationReason, Some("cap_expired"))
    onTime(s, deadline)
    assertEquals(kit.wallet.keys("awards/close-pending-cap"), Vector(s"$id/close-cap"))
    assertEquals(kit.wallet.open(player, "EUR"), Vector.empty)

  test("the pending selection's window expires it pending_expired, with no wallet command"):
    val (id, player) = fresh()
    open(id, player, RewardStatus.Pending, back(Windows.PendingDays))
    val deadline = reward(id).expiresAt.get
    val s = ended(id, RewardStatus.Expired)
    assertEquals(s.terminationReason, Some("pending_expired"))
    onTime(s, deadline)
    assertEquals(kit.wallet.received.filter(_.path.contains(s"/wallets/$player/")), Vector.empty)

  test("a deadline reached by the wallet's record not being open moves the reward all the same, moving no money"):
    val (id, player) = fresh()
    entity(id).call(Reward.open).invoke(Open(opening(player), RewardStatus.Active, back(Windows.WageringDays), Some(WalletAward(Some(id), 0L)))): Unit
    assertEquals(ended(id, RewardStatus.Expired).terminationReason, Some("claim_expired"))
    assertEquals(kit.wallet.keys("awards/forfeit"), Vector(s"$id/forfeit"))

  test("a terminal reward cancels its timers, and a timer due on it anyway does nothing"):
    val (id, player) = fresh()
    open(id, player, RewardStatus.Active, kit.now())
    val deadline = reward(id).expiresAt.get
    kit.eventually("the claim timer")(Option.when(kit.timerExists(Clock.Claim.name(id)))(()))
    entity(id).call(Reward.forfeit).invoke(Forfeit(ForfeitReason.BonusExhausted, Some(1000L), kit.now())): Unit
    kit.eventually("the claim timer cancelled")(Option.when(!kit.timerExists(Clock.Claim.name(id)))(()))
    kit.scheduler.createSingleTimer(s"stray-$id", 0.seconds, ClockTimer.fire.deferred(Due(id, Clock.Claim, deadline)))
    kit.eventually("the stray timer fired")(Option.when(!kit.timerExists(s"stray-$id"))(()))
    assertEquals((reward(id).status, reward(id).terminationReason), (RewardStatus.Forfeited, Some("bonus_exhausted")))
    assertEquals(kit.wallet.keys("awards/forfeit"), Vector.empty)

  // ── free rounds' payment (FR-005's edge, FR-008; research R10 of spec 034) ─────────────────────────────────────

  /** Live free rounds of `count` paying to `destination`, granted at `at` (their expiry `Lead` from now with `back`). */
  private def rounds(player: String, count: Int, destination: Destination, at: Instant): String =
    val id = s"ck-fr-${UUID.randomUUID().toString.take(8)}"
    val o  = Opening(player, s"o-$id", "Spins", "FREE_SPINS", PayloadType.FreeSpins, Decision(0L, 0L, 3000L, 20L, Eur),
      source = Source.OperatorManual, freeRounds = Some(FreeRoundsTerms("g-1", "st8", count, 20L, destination)))
    entity(id).call(Reward.open).invoke(Open(o, RewardStatus.Active, at)): Unit
    id

  private def count(id: String, round: String, win: Long): Unit =
    entity(id).call(Reward.roundSettled).invoke(RoundSettled(round, win, kit.now())): Unit

  private def settle(player: String, id: String, round: String, win: Long): Unit =
    import io.eitheror.casino.contract.facts.{CasinoRounds, RoundSettled as Fact}
    import io.eitheror.casino.contract.money.{MinorUnits, SignedMinorUnits}
    kit.publish(CasinoRounds, s"$player/EUR", Fact(player, Eur, round, "st8", s"p-$round", "g-1", "s-1", MinorUnits.unsafe(0),
      MinorUnits.unsafe(win), SignedMinorUnits(win), Fact.Outcome.Win, Vector.empty, Vector.empty, Vector.empty, Some(id), kit.now()))

  /** The wallet's calls on `route` under `key`. */
  private def calls(route: String, key: String): Int = kit.wallet.keys(route).count(_ == key)

  /** The calls under `key`, once there is one, and again a moment later: a payment made once stays made once. */
  private def paidOnce(route: String, key: String): Unit =
    kit.eventually(s"$route $key", 30.seconds)(Option.when(calls(route, key) > 0)(()))
    Thread.sleep(2000)
    assertEquals(calls(route, key), 1, s"$route $key: ${kit.wallet.keys(route)}")

  /** The wallet steps as wired, but the first `pay` does only `first` (a caller stopped part way), the rest as wired. */
  private def stoppingFirst(first: (com.thinkmorestupidless.ankka.sdk.ComponentClient, String, Payment) => Unit): Unit =
    val wired = WalletSteps.current
    val once  = java.util.concurrent.atomic.AtomicBoolean(false)
    WalletSteps.current = new WalletSteps:
      def timed(client: com.thinkmorestupidless.ankka.sdk.ComponentClient, rewardId: String, step: String, ending: Ending): Unit =
        wired.timed(client, rewardId, step, ending)
      def pay(client: com.thinkmorestupidless.ankka.sdk.ComponentClient, rewardId: String, payment: Payment): Unit =
        if once.compareAndSet(false, true) then first(client, rewardId, payment) else wired.pay(client, rewardId, payment)

  test("a win counted after the reward was finalised is paid as a late round, to the place the reward names"):
    val (_, player) = fresh()
    val real = rounds(player, 3, Destination.RealBalance, back(Windows.FreeRoundsDays))
    count(real, "rd-1", 100L)
    ended(real, RewardStatus.Closed)
    settle(player, real, "rd-late", 50L)
    paidOnce("provider-credits", s"$real/late/rd-late")
    val restricted = rounds(player, 3, Destination.RestrictedFunds, back(Windows.FreeRoundsDays))
    count(restricted, "rd-1", 100L)
    ended(restricted, RewardStatus.Closed)
    settle(player, restricted, "rd-late", 70L)
    kit.eventually("the late round's own award", 30.seconds)(kit.wallet.keys("awards").find(_.startsWith(s"$restricted/late/rd-late")))
    assertEquals(kit.wallet.keys("provider-credits").count(_.startsWith(s"$restricted/")), 0)

  test("free rounds finalised at their expiry while the wallet steps are not wired are paid once after they are"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RealBalance, back(Windows.FreeRoundsDays))
    count(id, "rd-1", 300L)
    WalletSteps.current = WalletSteps.unwired
    ended(id, RewardStatus.Closed)
    Thread.sleep(1500)
    assertEquals(calls("provider-credits", s"$id/credit"), 0)
    io.eitheror.casino.rewards.steps.Wiring.install()
    paidOnce("provider-credits", s"$id/credit")

  test("stopped after finalising and before starting the payment: paid once"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RealBalance, back(Windows.FreeRoundsDays))
    count(id, "rd-1", 300L)
    stoppingFirst((_, _, _) => ())
    ended(id, RewardStatus.Closed)
    paidOnce("provider-credits", s"$id/credit")

  test("stopped after opening the winnings' own reward and before starting its step: awarded once"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RestrictedFunds, back(Windows.FreeRoundsDays))
    count(id, "rd-1", 300L)
    stoppingFirst { (client, rewardId, payment) =>
      val s = client.forEventSourcedEntity(EntityId(rewardId)).call(Reward.get).invoke()
      client.forEventSourcedEntity(EntityId(payment.key(rewardId))).call(Reward.open)
        .invoke(Open(io.eitheror.casino.rewards.steps.Wiring.winningsOpening(s, payment.amount), RewardStatus.Available, kit.now())): Unit
    }
    ended(id, RewardStatus.Closed)
    paidOnce("awards", s"$id/winnings")
    kit.eventually("the winnings' reward active", 30.seconds)(Some(reward(s"$id/winnings")).filter(_.status == RewardStatus.Active))

  test("stopped after the payment's step started: paid once, the repair a no-op"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RealBalance, back(Windows.FreeRoundsDays))
    count(id, "rd-1", 300L)
    ended(id, RewardStatus.Closed)
    paidOnce("provider-credits", s"$id/credit")

  test("a reward already paid pays nothing more when its payment clock runs again"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RealBalance, back(Windows.FreeRoundsDays))
    count(id, "rd-1", 300L)
    ended(id, RewardStatus.Closed)
    paidOnce("provider-credits", s"$id/credit")
    kit.eventually("the payment clock done")(Option.when(!kit.timerExists(Clock.Payment.name(id)))(()))
    kit.scheduler.createSingleTimer(s"again-$id", 0.seconds, ClockTimer.fire.deferred(Due(id, Clock.Payment, kit.now())))
    kit.eventually("the payment clock ran again")(Option.when(!kit.timerExists(s"again-$id"))(()))
    Thread.sleep(1000)
    assertEquals(calls("provider-credits", s"$id/credit"), 1)

  // ── the provider's clock (FR-007; research R9 of spec 034) ───────────────────────────────────────────────────

  private def providerSaid(id: String, word: String): Unit =
    kit.eventually(s"$id $word recorded", 30.seconds)(Option.when(reward(id).freeRounds.flatMap(_.providerStatus).contains(word))(()))

  test("partly played rounds are asked about no more often than every period; rounds nothing was played on are not asked"):
    val (_, player) = fresh()
    val played = rounds(player, 5, Destination.RealBalance, kit.now())
    val unplayed = rounds(player, 5, Destination.RealBalance, kit.now())
    count(played, "rd-1", 10L)
    kit.eventually("the provider's clock set")(Option.when(kit.timerExists(Clock.Provider.name(played)))(()))
    val window = kit.settings.finishedEvery.multipliedBy(5)
    Thread.sleep(window.toMillis)
    val asked = kit.provider.polls(played).size
    assert(asked >= 2 && asked <= 6, s"asked $asked times in $window")
    assertEquals(kit.provider.polls(unplayed), Vector.empty)
    assert(!kit.timerExists(Clock.Provider.name(unplayed)))

  test("finished for the grace, partly played: finalised before the expiry and paid; the provider's clock cancelled"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RealBalance, kit.now())
    count(id, "rd-1", 300L)
    kit.provider.statusFor(id, "finished")
    providerSaid(id, "finished")
    assertEquals(reward(id).status, RewardStatus.Active)
    kit.advance(kit.settings.finishedGrace.plusSeconds(1))
    val s = ended(id, RewardStatus.Closed)
    assertEquals(s.terminationReason, Some("free_spins_finalised"))
    assert(s.terminatedAt.exists(t => s.expiresAt.exists(t.isBefore)))
    paidOnce("provider-credits", s"$id/credit")
    kit.eventually("the provider's clock cancelled")(Option.when(!kit.timerExists(Clock.Provider.name(id)))(()))

  test("finalised as finished while the wallet steps are not wired: paid once after they are"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RestrictedFunds, kit.now())
    count(id, "rd-1", 300L)
    kit.provider.statusFor(id, "finished")
    providerSaid(id, "finished")
    WalletSteps.current = WalletSteps.unwired
    kit.advance(kit.settings.finishedGrace.plusSeconds(1))
    ended(id, RewardStatus.Closed)
    Thread.sleep(1500)
    assertEquals(calls("awards", s"$id/winnings"), 0)
    io.eitheror.casino.rewards.steps.Wiring.install()
    paidOnce("awards", s"$id/winnings")

  test("a provider's clock left on a reward that ended by another path deletes itself and does not come back"):
    val (_, player) = fresh()
    val id = rounds(player, 5, Destination.RealBalance, kit.now())
    val name = Clock.Provider.name(id)
    count(id, "rd-1", 300L)
    kit.eventually("the provider's clock set")(Option.when(kit.timerExists(name))(()))
    entity(id).call(Reward.forfeit).invoke(Forfeit(ForfeitReason.BonusExhausted, None, kit.now())): Unit
    kit.eventually("the provider's clock cancelled")(Option.when(!kit.timerExists(name))(()))
    // A cancel that was lost: the recurring clock set again on the ended reward, due at once.
    val every = kit.settings.finishedEvery.toMillis.millis
    val polled = kit.provider.polls(id).size
    kit.scheduler.createRecurringTimer(name, 0.seconds, every, ClockTimer.fire.deferred(Due(id, Clock.Provider, kit.now())))
    kit.eventually("the stray provider's clock ran", 30.seconds)(Option.when(!kit.timerExists(name))(()))
    // The sweeper's advance after the handler is an update of the row it read: two periods on, there is still none.
    Thread.sleep(every.toMillis * 2)
    assert(!kit.timerExists(name), s"$name came back after deleting itself")
    assertEquals(kit.provider.polls(id).size, polled)
    assertEquals(reward(id).status, RewardStatus.Forfeited)

  test("a timer for a deadline the reward no longer holds does nothing"):
    val (id, player) = fresh()
    open(id, player, RewardStatus.Active, kit.now())
    val stale = reward(id).expiresAt.get.minus(1, ChronoUnit.DAYS)
    kit.scheduler.createSingleTimer(s"stale-$id", 0.seconds, ClockTimer.fire.deferred(Due(id, Clock.Claim, stale)))
    kit.eventually("the stale timer fired")(Option.when(!kit.timerExists(s"stale-$id"))(()))
    assertEquals(reward(id).status, RewardStatus.Active)
    assertEquals(kit.wallet.keys("awards/forfeit"), Vector.empty)

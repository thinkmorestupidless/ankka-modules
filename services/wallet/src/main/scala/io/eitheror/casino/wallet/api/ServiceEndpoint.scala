package io.eitheror.casino.wallet.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import com.thinkmorestupidless.ankka.core.{Codecs, EntityId}
import com.thinkmorestupidless.ankka.http.*
import com.thinkmorestupidless.ankka.runtime.{SqlFragment, ViewClient}
import com.thinkmorestupidless.ankka.runtime.SqlSyntax.*
import com.thinkmorestupidless.ankka.sdk.ComponentClient
import io.eitheror.casino.contract.Layout.GrantTarget
import io.eitheror.casino.contract.access.Routes
import io.eitheror.casino.contract.money.{Currency, Key}
import io.eitheror.casino.wallet.accounts.{AccountBalance, AccountEntity, AccountMoveStart, AccountMoveWorkflow, AccountState, SetCreditLine}
import io.eitheror.casino.wallet.config.{BrandConfigEntity, SetBetSwitches}
import io.eitheror.casino.wallet.settlement.{SettlementStart, SettlementWorkflow}
import io.eitheror.casino.wallet.deposits.{DepositStart, DepositWorkflow}
import io.eitheror.casino.wallet.entity.*
import io.eitheror.casino.wallet.payments.{PaymentEntity, PaymentOutcome}
import io.eitheror.casino.wallet.publish.Facts
import io.eitheror.casino.wallet.views.*
import io.eitheror.casino.wallet.wire.*
import io.eitheror.casino.wallet.wire.Wire.given

import java.time.Instant
import io.eitheror.casino.contract.http.Json

/**
 * The routes of the project's own services (no token: the caller's identity is the platform's) and
 * the two routes the brand grants `payments`/`merchant` (spec 001 FR-016), under
 * `/v1/casino/brands/<brand>`. Each route group names the services that call it, and no other
 * (spec 034 FR-011, research/callers.md rows 15 to 21); a route nothing calls admits no one. The brand is this project's, fixed in the prefix: another brand's path
 * matches no route (FR-032, spec 001 FR-005).
 *
 * Thin: boundary checks (key present, amount whole, currency a code); every rule is the entity's. A
 * deposit is a `DepositWorkflow` the route starts and polls (FR-022, research R17); a bet asks
 * nothing of anyone, the provider's workflow having asked `responsible-gambling` (spec 003).
 */
final class ServiceEndpoint(
    client: ComponentClient,
    views: ViewClient,
    brand: String,
    clock: () => Instant = () => Instant.now(),
    /**
     * This service's project, which `Routes.serviceNamed` admits by name (an authenticating ACL is not
     * told its own): the brand's project is its slug; the integration kit's is `local`.
     */
    project: String = "",
    /** Who may read `wallet/status` (spec 030 W4): the operators `WalletService` names, and no service (spec 034 FR-011, D7). */
    statusAcl: Acl = Acl.DenyAll,
    /**
     * The grants the brand makes on this service's routes: the modules' (Layout.BrandGrantsMade); a
     * kit gives the pool's clearing its grant on the clearing routes (spec 022 FR-013), as a brand
     * bound to a pool will (spec 024).
     */
    grants: Vector[io.eitheror.casino.contract.Layout.Grant] = io.eitheror.casino.contract.Layout.BrandGrantsMade
) extends HttpEndpoint(s"/v1/casino/brands/$brand"):
  import ServiceEndpoint.{*, given}

  /** Every route names its callers in a `withAcl` group below; nothing is admitted by the endpoint alone. */
  val acl: Acl = Acl.DenyAll

  // ── who calls which routes (spec 034 FR-011; research/callers.md row 16) ──
  private val gameProvider        = Routes.serviceOf("game-provider")
  private val gameProviderRewards = Routes.serviceOf("game-provider", "rewards")
  private val rewards             = Routes.serviceOf("rewards")
  private val payouts             = Routes.serviceOf("payouts")
  private val payoutsSupport      = Routes.serviceOf("payouts", "support-agent")
  private val gameProviderSupport = Routes.serviceOf("game-provider", "support-agent")
  private val supportAgent        = Routes.serviceOf("support-agent")
  private val exchange            = Routes.serviceOf("exchange")
  /**
   * Spec 002's routes no service calls (bet switches, adjustments, lifetime totals, sums): the
   * backoffice reaches adjustments and lifetime totals on the operator prefix. Spec 002 gives them a
   * caller when one needs them (spec 034 D6).
   */
  private val noCaller            = Acl.DenyAll

  private val transactions = views.forView(TransactionsView)
  private val sums         = views.forView(SumsView)
  private val lifetime     = views.forView(LifetimeTotalsView)

  private def wallet(player: String, currency: String) = client.forEventSourcedEntity(WalletEntity.id(player, currency))
  private def brandConfig = client.forKeyValueEntity(BrandConfigEntity.Id).call(BrandConfigEntity.get).invoke()

  /** The boundary: a currency code, a key, a whole amount; then the command, rendered. */
  private def money(currency: String)(command: => Either[Respond[Json], Outcome]): Respond[Json] =
    Currency.from(currency) match
      case Left(message) => Wire.refusal("INVALID_REQUEST", message)
      case Right(_)      => command.fold(identity, Wire.outcome(_, currency))

  private def key(k: Option[String]): Either[Respond[Json], String] = Key.from(k).map(_.value).left.map(_ => Wire.missingKey)
  private def amount(a: AmountText): Either[Respond[Json], Long]   = a.minorUnits.map(_.value).left.map(Wire.invalidAmount)

  /** A label for the facts (spec 016 G4); an empty one is none. */
  private def label(value: Option[String]): Option[String] = value.map(_.trim).filter(_.nonEmpty)

  // ── freshness (spec 030 W4) ──────────────────────────────────────────────

  withAcl(statusAcl) {
    get("/wallet/status") { () =>
      io.eitheror.casino.wallet.freshness.Freshness.answer(io.eitheror.casino.wallet.freshness.Freshness.of(client))
    }
  }

  // ── bets (game-provider) ──────────────────────────────────────────────────

  withAcl(gameProvider) {
  postBody("/wallets/{player}/{currency}/bets") { (player: String, currency: String, r: BetRequest) =>
    money(currency) {
      for k <- key(r.key); a <- amount(r.amount) yield
        val switches = brandConfig.switchesFor(r.gameType)
        wallet(player, currency).call(WalletEntity.placeBet)
          .invoke(PlaceBet(k, r.roundId, r.gameId, r.sessionId, r.provider, r.category, a, r.allowNegative.getOrElse(false), switches, clock(),
            label(r.gameRoundId)))
    }
  }

  postBody("/wallets/{player}/{currency}/wins") { (player: String, currency: String, r: WinRequest) =>
    money(currency)(for k <- key(r.key); a <- amount(r.amount) yield wallet(player, currency).call(WalletEntity.creditWin).invoke(CreditWin(k, r.roundId, a, clock(), r.betKey, label(r.gameRoundId), label(r.sessionId))))
  }

  postBody("/wallets/{player}/{currency}/rollbacks") { (player: String, currency: String, r: RollbackRequest) =>
    money(currency)(key(r.key).map(k => wallet(player, currency).call(WalletEntity.rollbackBet).invoke(RollbackBet(k, r.roundId, r.betKey, clock(), label(r.gameRoundId), label(r.sessionId)))))
  }

  postBody("/wallets/{player}/{currency}/losses") { (player: String, currency: String, r: LossRequest) =>
    money(currency)(key(r.key).map(k => wallet(player, currency).call(WalletEntity.settleLoss).invoke(SettleLoss(k, r.roundId, clock(), r.betKey, label(r.gameRoundId), label(r.sessionId)))))
  }

  }

  withAcl(gameProviderRewards) {
  postBody("/wallets/{player}/{currency}/provider-credits") { (player: String, currency: String, r: ProviderCreditRequest) =>
    money(currency)(for k <- key(r.key); a <- amount(r.amount) yield
      wallet(player, currency).call(WalletEntity.providerCredit).invoke(ProviderCredit(k, a, r.providerRef, r.reason, r.actor, clock())))
  }

  }

  // ── restricted funds (rewards) ────────────────────────────────────────────

  withAcl(rewards) {
  postBody("/wallets/{player}/{currency}/awards") { (player: String, currency: String, r: AwardRequest) =>
    money(currency) {
      for k <- key(r.key); a <- amount(r.amount) yield
        val rules = Rules(r.maxStake, r.maxStakeEnforcement, r.contributionDefault, r.contributionOverrides, r.scopeInclude,
          r.scopeExclude, r.scopeViolationMode, r.fundingOrder, r.winAllocation, r.releaseProgressScope, r.forfeitOnWithdrawal)
        wallet(player, currency).call(WalletEntity.award).invoke(Award(k, r.bonusRef.getOrElse(""), a, r.wageringMultiplier, r.maxWin,
          r.priority.getOrElse(0L), r.expiresAt, rules, Award.limit(r.maxConcurrentGrants, brandConfig.maxConcurrentAwards), clock()))
    }
  }

  postBody("/wallets/{player}/{currency}/awards/forfeit") { (player: String, currency: String, r: GrantRequest) =>
    money(currency)(key(r.key).map(k => wallet(player, currency).call(WalletEntity.forfeit).invoke(ForfeitAward(k, r.grantRef, clock()))))
  }

  postBody("/wallets/{player}/{currency}/awards/cancel") { (player: String, currency: String, r: CancelRequest) =>
    money(currency)(key(r.key).map(k =>
      wallet(player, currency).call(WalletEntity.cancel).invoke(CancelAward(k, r.grantRef, clock(), r.requireBaseline))))
  }

  postBody("/wallets/{player}/{currency}/awards/close-pending-cap") { (player: String, currency: String, r: GrantRequest) =>
    money(currency)(key(r.key).map(k => wallet(player, currency).call(WalletEntity.closePendingCap).invoke(ClosePendingCap(k, r.grantRef, clock()))))
  }

  /** The grant to make primary rides in the body: a handler takes at most two path parameters. */
  postBody("/wallets/{player}/{currency}/awards/switch") { (player: String, currency: String, r: GrantRequest) =>
    money(currency) {
      for
        k <- key(r.key)
        g <- r.grantRef.filter(_.nonEmpty).toRight(Wire.refusal("INVALID_REQUEST", "grantRef_required"))
      yield wallet(player, currency).call(WalletEntity.switchPrimary).invoke(SwitchPrimary(k, g, clock()))
    }
  }

  get("/wallets/{player}/{currency}/restricted-funds") { (player: String, currency: String) =>
    Wire.json(200, wallet(player, currency).call(WalletEntity.restrictedFundsStatus).invoke())
  }

  }

  withAcl(noCaller) {
  putBody("/wallet-config/bet-switches") { (r: BetSwitchesRequest) =>
    val by = caller match
      case Caller.Service(_, name) => name
      case other                   => other.toString
    Wire.json(200, client.forKeyValueEntity(BrandConfigEntity.Id).call(BrandConfigEntity.setBetSwitches)
      .invoke(SetBetSwitches(r.contributionRateByGameType, r.bonusWageringCounts, r.partialSplitsAllowed, r.maxConcurrentAwards, by, clock())))
  }

  }

  // ── holds (payouts) ───────────────────────────────────────────────────────

  withAcl(payouts) {
  postBody("/wallets/{player}/{currency}/holds") { (player: String, currency: String, r: HoldRequest) =>
    money(currency)(for k <- key(r.key); a <- amount(r.amount) yield
      wallet(player, currency).call(WalletEntity.hold).invoke(Hold(k, a, r.playerConfirmed, clock())))
  }

  }

  withAcl(payoutsSupport) {
  get("/wallets/{player}/{currency}/holds/preview") { (player: String, currency: String) =>
    AmountText(query.required[String]("amount")).minorUnits match
      case Left(e)  => Wire.invalidAmount(e)
      case Right(a) => Wire.json(200, wallet(player, currency).call(WalletEntity.previewHold).invoke(PreviewHold(a.value)))
  }

  }

  withAcl(payouts) {
  /** `requestId` rides in the body for the same reason as the grant (two path parameters at most). */
  postBody("/wallets/{player}/{currency}/holds/release") { (player: String, currency: String, r: HoldLifecycleRequest) =>
    money(currency) {
      for
        k <- key(r.key)
        o <- r.outcome.filter(Set("cancelled", "rejected", "failed")).toRight(Wire.refusal("INVALID_REQUEST", "outcome is one of cancelled, rejected, failed"))
      yield wallet(player, currency).call(WalletEntity.release).invoke(Release(k, r.requestId, o, clock()))
    }
  }

  postBody("/wallets/{player}/{currency}/holds/confirm") { (player: String, currency: String, r: HoldLifecycleRequest) =>
    money(currency)(key(r.key).map(k => wallet(player, currency).call(WalletEntity.confirm).invoke(Confirm(k, r.requestId, clock()))))
  }

  postBody("/wallets/{player}/{currency}/holds/reverse") { (player: String, currency: String, r: HoldLifecycleRequest) =>
    money(currency)(key(r.key).map(k => wallet(player, currency).call(WalletEntity.reverse).invoke(Reverse(k, r.requestId, clock()))))
  }

  }

  // ── adjustments: no service calls them (the backoffice's go to the operator prefix) ──

  withAcl(noCaller) {
  postBody("/wallets/{player}/{currency}/adjustments") { (player: String, currency: String, r: AdjustRequest) =>
    money(currency) {
      for
        k <- key(r.key)
        a <- r.amount.signed.map(_.value).left.map(Wire.invalidAmount)
      yield wallet(player, currency).call(WalletEntity.adjust)
        .invoke(Adjust(k, if r.walletType == "bonus" || r.walletType == "restricted" then "restricted" else "real", a, r.reason, r.category, r.actor, clock()))
        .copy(repeated = None) // spec 030 W2's mark is the operator route's only
    }
  }

  }

  // ── reads ─────────────────────────────────────────────────────────────────

  withAcl(gameProviderSupport) {
  get("/wallets/{player}/{currency}/balance") { (player: String, currency: String) =>
    Wire.json(200, wallet(player, currency).call(WalletEntity.balance).invoke())
  }
  }

  withAcl(Routes.playersOnly) {
  get("/wallets/{player}/{currency}/deposit-sums") { (player: String, currency: String) =>
    Wire.json(200, wallet(player, currency).call(WalletEntity.depositSums).invoke(DepositSumsAt(clock())))
  }
  }

  withAcl(noCaller) {
  get("/wallets/{player}/{currency}/lifetime-totals") { (player: String, currency: String) =>
    val id = s"$player/$currency"
    Wire.json(200, lifetime.get(id).getOrElse(LifetimeTotals(id, 0L, 0L, 0L)))
  }

  get("/wallets/{player}/{currency}/sums") { (player: String, currency: String) =>
    Wire.json(200, ServiceEndpoint.sum(sums, player, currency, query.required[String]("type"),
      query.optional[String]("from").getOrElse("0000-01-01"), query.optional[String]("to").getOrElse("9999-12-31")))
  }
  }

  withAcl(supportAgent) {
  get("/wallets/{player}/{currency}/transactions") { (player: String, currency: String) =>
    Wire.json(200, TransactionsQuery.page(transactions, s"$player/$currency", query.optional[String]("type"),
      query.optional[String]("walletType"), query.optional[Long]("from"), query.optional[Long]("to"),
      query.optional[Int]("page").getOrElse(0), query.optional[Int]("pageSize").getOrElse(50)))
  }
  }

  // ── spec 022: reservations (the exchange) ─────────────────────────────────

  /** A spec 022 amount: whole minor units and above zero (spec 001 FR-026). */
  private def positive(a: AmountText): Either[Respond[Json], Long] =
    amount(a).flatMap(v => if v > 0 then Right(v) else Left(Wire.refusal("INVALID_REQUEST", s"the amount ${a.text} is not above zero",
      Map("amount" -> a.text))))

  withAcl(exchange) {
  postBody("/wallets/{player}/{currency}/reservations") { (player: String, currency: String, r: ReservationRequest) =>
    money(currency)(for k <- key(r.key); a <- positive(r.amount) yield
      wallet(player, currency).call(WalletEntity.reserve).invoke(Reserve(k, a, clock())))
  }

  postBody("/wallets/{player}/{currency}/reservations/release") { (player: String, currency: String, r: ReleaseReservationRequest) =>
    money(currency) {
      for
        o <- key(r.orderId)
        n <- r.sequence.toRight(Wire.missingKey)
        a <- positive(r.amount)
      yield wallet(player, currency).call(WalletEntity.releaseReservation).invoke(ReleaseReservation(s"$o/$n", o, a, clock()))
    }
  }

  // ── spec 022: settlement (FR-004) ─────────────────────────────────────────

  postBody("/settlements") { (r: SettlementRequest) =>
    Currency.from(r.currency) match
      case Left(message) => Wire.refusal("INVALID_REQUEST", message)
      case Right(_) =>
        val answer =
          for
            t <- key(r.tradeId)
            a <- positive(r.amount)
            u <- r.unused.fold(Right(0L))(amount)
            _ <- drawn(a, u)
            _ <- Either.cond(r.buyer != r.seller, (), Wire.refusal("INVALID_REQUEST", "a trade's buyer and seller are two players"))
          yield
            val start = SettlementStart(t, r.currency, r.buyer, r.orderId, r.seller, a, u, clock())
            val flow  = client.forWorkflow(SettlementWorkflow.id(r.currency, t))
            Flows.answer(flow.call(SettlementWorkflow.start).invoke(start): Unit, {
              val s = flow.call(SettlementWorkflow.status).invoke()
              Flows.Seen(s.digest, s.request.map(_.amount), s.outcome)
            }, SettlementWorkflow.digest(start), "settle", t)
        answer.fold(identity, o =>
          if !o.accepted then Wire.outcome(o, r.currency)
          else Wire.json(200, SettlementReply(SettlementBuyer(o.realBalance, o.reserved.getOrElse(0L), o.available.getOrElse(0L), o.transactionId),
            SettlementSeller(o.counterpartyRealBalance.getOrElse(0L), o.counterpartyTransactionId), r.currency)))
  }
  }

  // ── spec 022: non-player accounts (FR-005 to FR-008, FR-012) ──────────────

  private def accountKind(kind: String): Either[Respond[Json], String] =
    Either.cond(AccountState.Kinds(kind), kind, Wire.refusal("INVALID_REQUEST", s"an account is pool or clearing, not '$kind'"))

  /** A move as its flow: claimed under the caller's key, then answered from the flow (research R4). */
  private def move(kind: String, name: String, currency: String, direction: String, purpose: String, player: String, amount: Long,
      k: String, reference: String, orderId: Option[String] = None, unused: Long = 0L): Respond[Json] =
    val accountId = s"$kind/$name/$currency"
    val start     = AccountMoveStart(accountId, direction, purpose, player, amount, k, reference, principal.subject, clock(), orderId, unused)
    val flow      = client.forWorkflow(AccountMoveWorkflow.id(accountId, k))
    val o = Flows.answer(flow.call(AccountMoveWorkflow.start).invoke(start): Unit, {
      val s = flow.call(AccountMoveWorkflow.status).invoke()
      Flows.Seen(s.digest, s.request.map(_.amount), s.outcome)
    }, AccountMoveWorkflow.digest(start), purpose, k)
    if !o.accepted then Wire.outcome(o, currency)
    else Wire.json(200, AccountMoveReply(MoveWallet(o.realBalance, o.reserved.getOrElse(0L), o.available.getOrElse(0L), o.transactionId),
      MoveAccount(o.accountBalance.getOrElse(0L), o.counterpartyTransactionId), currency))

  private def onPool(kind: String)(answer: => Respond[Json]): Respond[Json] =
    accountKind(kind).flatMap(k => Either.cond(k == AccountState.Pool, k,
      Wire.refusal("INVALID_REQUEST", "splits, merges and resolution payments are on a pool account"))).fold(identity, _ => answer)

  /** Only a split is charged from a reservation (FR-008a); a merge or a clearing move naming an order is a mistake. */
  private def noOrder(r: AccountMoveRequest): Either[Respond[Json], Unit] =
    Either.cond(r.orderId.isEmpty && r.unused.isEmpty, (), Wire.refusal("INVALID_REQUEST", "only a split is charged from a reservation"))

  /** What a reservation gives up, the amount and the unused part, fits in a Long; past it the entity would throw. */
  private def drawn(amount: Long, unused: Long): Either[Respond[Json], Unit] =
    Either.cond(amount <= Long.MaxValue - unused, (), Wire.refusal("INVALID_REQUEST", "the amount and the unused part together are too large"))

  /** A split's order and unused part: `unused` only with an order, and an order named by a key. */
  private def charged(r: AccountMoveRequest): Either[Respond[Json], (Option[String], Long)] =
    (r.orderId, r.unused) match
      case (None, None)    => Right((None, 0L))
      case (None, Some(_)) => Left(Wire.refusal("INVALID_REQUEST", "unused is released from an order's reservation; name the order"))
      case (Some(o), u)    => for k <- key(Some(o)); v <- u.fold(Right(0L))(amount) yield (Some(k), v)

  private val ownProject = if project.isEmpty then brand else project

  withAcl(Routes.serviceNamed(ownProject, Set("exchange"))) {
    postBody("/accounts/{kind}/{name}/splits") { (kind: String, name: String, r: AccountMoveRequest) =>
      onPool(kind) {
        Currency.from(r.currency).left.map(m => Wire.refusal("INVALID_REQUEST", m))
          .flatMap(_ => for k <- key(r.key); a <- positive(r.amount); c <- charged(r); _ <- drawn(a, c._2) yield (k, a, c))
          .fold(identity, (k, a, c) => move(kind, name, r.currency, AccountMoveWorkflow.ToAccount, Purpose.Split, r.player, a, k, k, c._1, c._2))
      }
    }

    postBody("/accounts/{kind}/{name}/merges") { (kind: String, name: String, r: AccountMoveRequest) =>
      onPool(kind) {
        Currency.from(r.currency).left.map(m => Wire.refusal("INVALID_REQUEST", m))
          .flatMap(_ => for k <- key(r.key); a <- positive(r.amount); _ <- noOrder(r) yield (k, a))
          .fold(identity, (k, a) => move(kind, name, r.currency, AccountMoveWorkflow.FromAccount, Purpose.Merge, r.player, a, k, k))
      }
    }

    /** A position is paid once: the key is the market and the position (FR-005). */
    postBody("/accounts/{kind}/{name}/payments") { (kind: String, name: String, r: ResolutionPaymentRequest) =>
      onPool(kind) {
        Currency.from(r.currency).left.map(m => Wire.refusal("INVALID_REQUEST", m))
          .flatMap(_ => for p <- key(r.positionId); a <- positive(r.amount) yield (p, a))
          .fold(identity, (p, a) =>
            move(kind, name, r.currency, AccountMoveWorkflow.FromAccount, Purpose.ResolutionPayment, r.player, a, s"$name/$p", p))
      }
    }

    get("/accounts/{kind}/{name}/balance") { (kind: String, name: String) =>
      val currency = query.required[String]("currency")
      accountKind(kind).flatMap(_ => Currency.from(currency).left.map(m => Wire.refusal("INVALID_REQUEST", m))).fold(identity, _ =>
        ServiceEndpoint.accountBalance(client.forEventSourcedEntity(AccountEntity.id(kind, name, currency)).call(AccountEntity.balance).invoke()))
    }
  }

  withAcl(Routes.serviceNamed(ownProject, Set("exchange"), Some(GrantTarget.Route("wallet", "POST", "/v1/casino/brands/{brand}/accounts/{kind}/{name}/moves")), grants)) {
    postBody("/accounts/{kind}/{name}/moves") { (kind: String, name: String, r: AccountMoveRequest) =>
      val direction = r.direction match
        case Some("to-wallet")   => Right(AccountMoveWorkflow.FromAccount)
        case Some("from-wallet") => Right(AccountMoveWorkflow.ToAccount)
        case _                   => Left(Wire.refusal("INVALID_REQUEST", "direction is to-wallet or from-wallet"))
      accountKind(kind)
        .flatMap(_ => Currency.from(r.currency).left.map(m => Wire.refusal("INVALID_REQUEST", m)))
        .flatMap(_ => for d <- direction; k <- key(r.key); a <- positive(r.amount); _ <- noOrder(r) yield (d, k, a))
        .fold(identity, (d, k, a) => move(kind, name, r.currency, d, Purpose.Clearing, r.player, a, k, k))
    }
  }

  withAcl(Routes.serviceNamed(ownProject, Set("exchange"), Some(GrantTarget.Route("wallet", "PUT", "/v1/casino/brands/{brand}/accounts/{kind}/{name}/credit-line")), grants)) {
    putBody("/accounts/{kind}/{name}/credit-line") { (kind: String, name: String, r: CreditLineRequest) =>
      accountKind(kind)
        .flatMap(_ => Currency.from(r.currency).left.map(m => Wire.refusal("INVALID_REQUEST", m)))
        .flatMap(_ => amount(r.creditLine))
        .fold(identity, line =>
          val account = client.forEventSourcedEntity(AccountEntity.id(kind, name, r.currency))
          val o       = account.call(AccountEntity.setCreditLine).invoke(SetCreditLine(line, principal.subject, clock()))
          if !o.accepted then Wire.outcome(o, r.currency)
          else ServiceEndpoint.accountBalance(account.call(AccountEntity.balance).invoke()))
    }
  }

  // ── erasure (FR-033) ──────────────────────────────────────────────────────

  /**
   * The wallet holds one personal field, an adjustment's reason, under the player's subject; destroying
   * the subject's key (ankka 042) erases it, so there is nothing else to delete, and the wallet confirms.
   * Until 042 ships this is a route `players` calls, admitted by name (Layout's erasure grant), and the
   * wallet records the player as erased, so no read answers the reason again (review S1).
   */
  withAcl(Acl.allowCallers(Callers.service("players"))) {
    post("/erasure/players/{playerId}") { (playerId: String) =>
      client.forKeyValueEntity(io.eitheror.casino.wallet.erasure.ErasedPlayerEntity.id(playerId))
        .call(io.eitheror.casino.wallet.erasure.ErasedPlayerEntity.record)
        .invoke(io.eitheror.casino.wallet.erasure.RecordErasure(java.time.Instant.now())): Unit
      Wire.json(200, ErasureReply(s"player/$playerId", confirmed = true, destroyed = Vector.empty,
        note = "the wallet's only personal field, an adjustment's reason, is held under this subject's key and is no longer answered"))
    }
  }

  // ── granted to payments/merchant (FR-022, FR-022a) ────────────────────────

  withAcl(Routes.granted(new GrantTarget.Route("wallet", "POST", "/v1/casino/brands/{brand}/wallets/{player}/{currency}/deposits"))) {
    postBody("/wallets/{player}/{currency}/deposits") { (player: String, currency: String, r: DepositRequest) =>
      money(currency) {
        for
          k <- key(r.paymentId)
          a <- amount(r.amount)
        yield
          val deposit = Deposit(k, a, r.paymentProvider, r.terminal, r.psp, r.scheme, brandConfig.turnover, clock())
          val flow    = client.forWorkflow(DepositWorkflow.id(player, currency, k))
          Flows.claim(flow.call(DepositWorkflow.start).invoke(DepositStart(player, currency, deposit)))
          Flows.await(flow.call(DepositWorkflow.status).invoke().outcome).getOrElse(Flows.pending)
      }
    }
  }

  withAcl(Routes.granted(new GrantTarget.Route("wallet", "POST", "/v1/casino/brands/{brand}/payments/{paymentId}/outcome"))) {
    postBody("/payments/{paymentId}/outcome") { (paymentId: String, r: OutcomeRequest) =>
      if !Facts.outcomeKinds.contains(r.outcome) then Wire.refusal("INVALID_REQUEST", s"'${r.outcome}' is not a payment outcome")
      else if Facts.needsCurrency(r.outcome) && r.currency.forall(c => Currency.from(c).isLeft) then
        Wire.refusal("INVALID_REQUEST", s"a ${r.outcome} outcome names its currency")
      else if r.outcome == PaymentOutcome.DisputeClosed && !Facts.validDisputeOutcome(r.disputeOutcome) then
        Wire.refusal(Refusals.InvalidOutcome, s"a closed dispute's disputeOutcome is won or lost, not '${r.disputeOutcome.getOrElse("")}'")
      else if r.outcome == PaymentOutcome.DisputeClosed && r.currency.exists(c => Currency.from(c).isLeft) then
        Wire.refusal("INVALID_REQUEST", s"'${r.currency.getOrElse("")}' is not a currency")
      else
        val recorded = client.forEventSourcedEntity(EntityId(paymentId)).call(PaymentEntity.record).invoke(
          PaymentOutcome(r.outcome, r.playerId, r.paymentProvider, r.terminal, r.amount, r.currency, r.code, r.reason, r.disputeOutcome, clock()))
        Wire.json(200, OutcomeReply(recorded = true, firstRecorded = recorded.recorded))
    }
  }

object ServiceEndpoint:
  given JsonValueCodec[ReservationRequest]        = Codecs.make[ReservationRequest]
  given JsonValueCodec[ReleaseReservationRequest] = Codecs.make[ReleaseReservationRequest]
  given JsonValueCodec[SettlementRequest]         = Codecs.make[SettlementRequest]
  given JsonValueCodec[AccountMoveRequest]        = Codecs.make[AccountMoveRequest]
  given JsonValueCodec[ResolutionPaymentRequest]  = Codecs.make[ResolutionPaymentRequest]
  given JsonValueCodec[CreditLineRequest]         = Codecs.make[CreditLineRequest]
  given JsonValueCodec[SettlementReply]           = Codecs.make[SettlementReply]
  given JsonValueCodec[AccountMoveReply]          = Codecs.make[AccountMoveReply]
  given JsonValueCodec[AccountBalanceReply]       = Codecs.make[AccountBalanceReply]

  /** A sum by type over a date range of days, from the sums view (FR-029). */
  def sum(rows: com.thinkmorestupidless.ankka.runtime.ViewQueries[SumRow], player: String, currency: String, kind: String, from: String,
      to: String): SumReply =
    val found = rows.where(
      jsonText("walletId") ++ sql" = ${s"$player/$currency"} AND " ++ jsonText("type") ++ sql" = $kind AND " ++
        jsonText("day") ++ sql" >= $from AND " ++ jsonText("day") ++ sql" <= $to"
    )
    SumReply(kind, found.map(_.total).sum, currency, found.map(_.count).sum)

  /** An account's balance as the service route answers it; an account no one has moved money through is not found. */
  def accountBalance(b: AccountBalance): Respond[Json] =
    if !b.found then Wire.refusal(Refusals.AccountNotFound, Refusals.accountNotFound(b.accountId))
    else Wire.json(200, AccountBalanceReply(b.balance, b.creditLine, b.floor, b.owner, b.currency))
  given JsonValueCodec[BetRequest]            = Codecs.make[BetRequest]
  given JsonValueCodec[WinRequest]            = Codecs.make[WinRequest]
  given JsonValueCodec[RollbackRequest]       = Codecs.make[RollbackRequest]
  given JsonValueCodec[LossRequest]           = Codecs.make[LossRequest]
  given JsonValueCodec[ProviderCreditRequest] = Codecs.make[ProviderCreditRequest]
  given JsonValueCodec[AwardRequest]          = Codecs.make[AwardRequest]
  given JsonValueCodec[CancelRequest]         = Codecs.make[CancelRequest]
  given JsonValueCodec[GrantRequest]          = Codecs.make[GrantRequest]
  given JsonValueCodec[KeyRequest]            = Codecs.make[KeyRequest]
  given JsonValueCodec[HoldRequest]           = Codecs.make[HoldRequest]
  given JsonValueCodec[HoldLifecycleRequest]  = Codecs.make[HoldLifecycleRequest]
  given JsonValueCodec[AdjustRequest]         = Codecs.make[AdjustRequest]
  given JsonValueCodec[DepositRequest]        = Codecs.make[DepositRequest]
  given JsonValueCodec[OutcomeRequest]        = Codecs.make[OutcomeRequest]
  given JsonValueCodec[BetSwitchesRequest]    = Codecs.make[BetSwitchesRequest]
  given JsonValueCodec[OutcomeReply]          = Codecs.make[OutcomeReply]
  given JsonValueCodec[ErasureReply]          = Codecs.make[ErasureReply]
  given JsonValueCodec[SumReply]              = Codecs.make[SumReply]
  /** Every field of a row is present, null where it does not apply, as the original's rows were (reads.feature). */
  given JsonValueCodec[TransactionsPage] =
    com.github.plokhotnyuk.jsoniter_scala.macros.JsonCodecMaker.make(
      com.github.plokhotnyuk.jsoniter_scala.macros.CodecMakerConfig.withTransientNone(false).withTransientDefault(false).withTransientEmpty(false))
  /** reserved and available are written at 0 too: the read reports both (spec 022 contracts/routes.md). */
  given JsonValueCodec[Balance] =
    com.github.plokhotnyuk.jsoniter_scala.macros.JsonCodecMaker.make(com.github.plokhotnyuk.jsoniter_scala.macros.CodecMakerConfig.withDiscriminatorFieldName(Some("type")).withAllowRecursiveTypes(true).withRequireDiscriminatorFirst(false).withTransientEmpty(false).withTransientNone(false).withTransientDefault(false))
  given JsonValueCodec[RestrictedFundsStatus] = Codecs.make[RestrictedFundsStatus]
  given JsonValueCodec[DepositSums]           = Codecs.make[DepositSums]
  given JsonValueCodec[LifetimeTotals]        = Codecs.make[LifetimeTotals]
  given JsonValueCodec[HoldPreview]           = Codecs.make[HoldPreview]
  given JsonValueCodec[io.eitheror.casino.wallet.config.BrandConfig] = Codecs.make[io.eitheror.casino.wallet.config.BrandConfig]

/** The erasure handler's confirmation (FR-033). */
final case class ErasureReply(subject: String, confirmed: Boolean, destroyed: Vector[String], note: String)

/** A hold's release, confirmation or reversal names the request in the body. */
final case class HoldLifecycleRequest(key: Option[String], requestId: String, outcome: Option[String] = None)

/** The outcome route's answer: recorded, and whether this call was the first to record it. */
final case class OutcomeReply(recorded: Boolean, firstRecorded: Boolean)

/** The original's `transaction-sum` answer. */
final case class SumReply(`type`: String, total: Long, currency: String, count: Long)

/** The original's transactions answer: `{transactions, page, pageSize, total}`. */
final case class TransactionsPage(transactions: Vector[TransactionRow], page: Int, pageSize: Int, total: Long)

/** The transactions read (FR-029): by wallet, optional type, wallet type and time range, newest first, paged. */
object TransactionsQuery:
  val MaxPageSize = 200

  def page(rows: com.thinkmorestupidless.ankka.runtime.ViewQueries[TransactionRow], walletId: String, kind: Option[String],
      walletType: Option[String], fromMillis: Option[Long], toMillis: Option[Long], page: Int, pageSize: Int): TransactionsPage =
    val size = math.max(1, math.min(pageSize, MaxPageSize))
    val condition =
      Vector(
        Some(jsonText("walletId") ++ sql" = $walletId"),
        kind.map(k => jsonText("type") ++ sql" = $k"),
        walletType.map(w => jsonText("walletType") ++ sql" = $w"),
        fromMillis.map(f => jsonNumber("createdAtMillis") ++ sql" >= $f"),
        toMillis.map(t => jsonNumber("createdAtMillis") ++ sql" <= $t")
      ).flatten.reduce((a, b) => a ++ SqlFragment.raw(" AND ") ++ b)
    val total = rows.count(condition)
    val found = rows.ordered(condition, jsonNumber("createdAtMillis") ++ SqlFragment.raw(" DESC, ") ++ jsonText("transactionId"),
      limit = (page + 1) * size)
    TransactionsPage(found.drop(page * size), page, size, total)

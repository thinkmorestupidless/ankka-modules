package io.eitheror.casino.pspgateway.api

import io.eitheror.casino.contract.http.Cidr

import com.thinkmorestupidless.ankka.http.*
import io.eitheror.casino.contract.access.Routes
import io.eitheror.casino.contract.http.CallerAddress
import io.eitheror.casino.pspgateway.Settings
import io.eitheror.casino.pspgateway.deposits.Webhooks
import io.eitheror.casino.pspgateway.http.Raw
import io.eitheror.casino.pspgateway.merchant.MerchantClient
import io.eitheror.casino.pspgateway.providers.{morphosis, Reply}
import io.eitheror.casino.pspgateway.sessions.Provider
import org.slf4j.LoggerFactory

/**
 * `/v1/webhooks`: the providers (contracts/routes.md). Every body is taken raw and verified in the
 * handler before anything is read from it (FR-010, FR-012).
 */
final class WebhooksEndpoint(ctx: Ctx) extends HttpEndpoint("/v1/webhooks"):
  val acl: Acl = Routes.public

  private val webhooks = Webhooks(ctx.components, MerchantClient.http(ctx.clients.services, ctx.settings.merchantService))

  /** The body untouched, with what the providers read beside it: Gigadat's query, Morphosis's token. */
  private def raw(body: String, extra: Map[String, String] = Map.empty): Raw =
    val query = WebhooksEndpoint.QueryNames.flatMap(n => request.query.raw(n).map(n -> _)).toMap
    Raw(body, request.header("content-type"), request.headers, query ++ extra)

  private val log = LoggerFactory.getLogger(classOf[WebhooksEndpoint])

  /**
   * Gigadat signs nothing, so its webhook is admitted by where it came from (spec 034 FR-013): with
   * source addresses configured, a sender outside them, or whose address cannot be read, is answered
   * `403 forbidden`, which Gigadat retries, and nothing is read or moved. The address is the edge's
   * (`CallerAddress`: the last forwarded entry); none configured turns the check off.
   */
  private def outsideGigadat: Option[Respond[Bytes]] =
    val sources = ctx.gigadatSources()
    if sources.isEmpty then None
    else
      val address = CallerAddress.resolve(request.caller, ctx.settings.project, request.header, false)
      if address.exists(Cidr.contains(sources, _)) then None
      else
        log.warn(s"gigadat webhook: forbidden, sender ${address.getOrElse("(no address)")} is outside ${Settings.GigadatSources}")
        Some(Refusal.reply(WebhooksEndpoint.Forbidden))

  private def deposit(provider: Provider, r: => Raw) = Refusal.guarded(Refusal.reply(webhooks.deposit(provider, r)))
  private def payout(provider: Provider, r: => Raw)  = Refusal.guarded(Refusal.reply(webhooks.payout(provider, r)))

  postBody("/dreamzpay") { (body: String) => deposit(Provider.DreamzPay, raw(body)) }
  postBody("/unityfinance") { (body: String) => deposit(Provider.UnityFinance, raw(body)) }
  postBody("/unityfinance/withdrawal") { (body: String) => payout(Provider.UnityFinance, raw(body)) }
  postBody("/t365") { (body: String) => deposit(Provider.T365, raw(body)) }
  postBody("/cozeni") { (body: String) => deposit(Provider.Cozeni, raw(body)) }
  postBody("/cozeni/withdrawal") { (body: String) => payout(Provider.Cozeni, raw(body)) }
  postBody("/eupaymentz") { (body: String) => deposit(Provider.EuPaymentz, raw(body)) }
  postBody("/gigadat") { (body: String) => outsideGigadat.getOrElse(deposit(Provider.Gigadat, raw(body))) }
  postBody("/bouncemoney") { (body: String) => deposit(Provider.BounceMoney, raw(body)) }
  postBody("/digitarium") { (body: String) => deposit(Provider.Digitarium, raw(body)) }
  postBody("/morphosis/deposit/{token}") { (token: String, body: String) =>
    deposit(Provider.Morphosis, raw(body, Map(morphosis.Morphosis.TokenKey -> token)))
  }
  postBody("/morphosis/withdrawal/{token}") { (token: String, body: String) =>
    payout(Provider.Morphosis, raw(body, Map(morphosis.Morphosis.TokenKey -> token)))
  }

object WebhooksEndpoint:
  /** A webhook from outside its provider's source addresses (spec 034 FR-013), as the original answers it. */
  val Forbidden: Reply = Reply.text(403, "forbidden\n")

  /**
   * The query parameters a provider's webhook reads: Gigadat's notice carries its reference there, as
   * `transaction`, or `transactionId` (spec 034 FR-003).
   */
  val QueryNames: Vector[String] = Vector("transaction", "transactionId", "status", "type", "merchantId", "brandId")

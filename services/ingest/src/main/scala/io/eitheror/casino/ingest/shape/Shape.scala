package io.eitheror.casino.ingest.shape

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.thinkmorestupidless.ankka.http.Caller
import io.eitheror.casino.contract.http.CallerAddress
import io.eitheror.casino.ingest.Json

import scala.jdk.CollectionConverters.*

/**
 * The public create into `merchant`'s command (004 `contracts/commands.md`): the key's sub-brand, never the
 * body's (FR-003), the request id given or minted, `amountCents` as `amount`, and every customer field as
 * the caller sent it (FR-008), which this service passes on and keeps nowhere.
 */
object Shape:
  /** `customerIp` is the key holder's statement of its customer's address, which merchant prefers to `clientIp` (spec 034 FR-012). */
  val CustomerFields: Vector[String] = Vector("customerEmail", "customerFirstName", "customerLastName", "customerPhone",
    "customerMobile", "customerProvince", "customerIp", "customerCountry", "customerCity", "customerAddress", "customerPostCode",
    "customerState")

  def toCommand(subBrand: String, requestId: String, checked: Checked, body: JsonNode, clientIp: String): ObjectNode =
    val command = Json.obj("subBrandId" -> subBrand, "transactionId" -> requestId, "amount" -> checked.amount,
      "currency" -> checked.currency, "country" -> checked.country, "customerId" -> checked.customerId,
      "redirectUrl" -> checked.redirectUrl, "clientIp" -> clientIp)
    CustomerFields.foreach(f => Option(body.get(f)).filterNot(_.isNull).foreach(v => command.set[JsonNode](f, v)))
    command

  /**
   * The shared project this service runs in. Fixed rather than read from settings: `payments` runs no
   * `player-site`, so the project only decides whom `CallerAddress` believes `X-Real-IP` from, and
   * ingest believes it from no forwarder.
   */
  val Project = "payments"

  /**
   * The caller's address (spec 034 FR-012, closing research R11 the other way): the last `X-Forwarded-For` entry,
   * the one the platform's edge appended, else empty. What the caller wrote in front, `X-Real-IP` from anyone but a
   * local caller, and `X-Test-IP` are never believed here.
   */
  def clientIp(caller: Caller, header: String => Option[String]): String =
    CallerAddress.resolve(caller, Project, header, trustTestHeader = false).getOrElse("")

  /** A submit's body is the player's choice of terminal and their entries: passed on as received. */
  def submitBody(body: JsonNode): JsonNode = body

  /** An abandon carries nothing. */
  def abandonBody: JsonNode = Json.obj()

  /** The names a body holds, for a test's and a log's sake: never its values. */
  def names(body: JsonNode): Vector[String] = body.properties.asScala.toVector.map(_.getKey)

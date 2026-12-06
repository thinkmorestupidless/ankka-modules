package io.eitheror.casino.modules

import com.fasterxml.jackson.databind.ObjectMapper
import com.thinkmorestupidless.ankka.controlplane.api.ServiceStatus

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Duration
import scala.collection.mutable
import scala.util.Try

/**
 * Each module `apply` moves from a version lock, recorded on the brand's `platform.modules` (spec 029
 * FR-012, research R7): before its first write the tool signs the person in through the operators'
 * realm's public client `casino-cli` by device code, and before writing each module's services it calls
 * the brand's `players` (`POST …/modules/changes`, contracts/modules-route.md) with that sign-in, so the
 * fact names the person, never a service identity (constitution III). Core with no `players` running is
 * recorded once its services are Ready; a core it moves is recorded to the `players` still running. A
 * failed record stops the apply there. The token is kept in memory for the run and written nowhere.
 */
trait ModuleRecorder:
  /** Signs the person in (the address and the code printed, then waiting): the run's session, or why not. */
  def signIn(out: Output): Either[String, ModuleRecorder.Session]

object ModuleRecorder:

  /** Keycloak's refusal of the device code when the operators' realm, or its `casino-cli`, is not there. */
  val NoCliClient: String = s"the operators' realm has no ${Realm.CliClient} client"

  /** One module's change: `applied` when none of its services ran, `moved` from the version they ran. */
  final case class Record(module: String, change: String, from: Option[String], version: String):
    def line: String = s"recorded $module $change ${from.fold(version)(f => s"$f -> $version")} (platform.modules)"

  /** The signed-in person, for the run. */
  trait Session:
    /** Calls players at `players` (its address) for brand `slug`: `Right` on `202`, else what players answered. */
    def record(players: String, slug: String, record: Record): Either[String, Unit]

  /**
   * What applying `lock` changes, read from the services running before it: per module the lock names, `applied`
   * when none of its services runs, `moved` when they run at another version; a module already at its locked
   * version is not recorded.
   */
  def records(lock: Lock, manifests: Vector[ModuleManifest], running: Vector[ServiceStatus]): Map[String, Record] =
    lock.modules.toVector.flatMap { (module, version) =>
      val names = manifests.find(_.name == module).map(_.services.map(_.name).toSet).getOrElse(Set.empty)
      val ran   = running.filter(s => names.contains(s.name)).flatMap(s => LockStatus.tag(s.image)).distinct.sorted
      if ran.isEmpty then Some(module -> Record(module, "applied", None, version.text))
      else if ran == Vector(version.text) then None
      else Some(module -> Record(module, "moved", Some(ran.mkString(", ")), version.text))
    }.toMap

  /** The brand's `players`, at the address the platform gives the exposed service. */
  def playersAt(cp: ControlPlane, project: String): Either[String, String] =
    cp.services(project).find(_.name == "players").flatMap(_.hostname)
      .toRight(s"players in $project has no address: it is not exposed, or the platform names no hostname")

  /**
   * [[LocalApply.Options.record]] for one run: the module's record through `session`, its `recorded …` line,
   * or `failed recording <m>: …`; nothing for a module the lock does not change.
   */
  def recording(session: Session, records: Map[String, Record], slug: String): (ControlPlane, String, String) => Option[Either[String, String]] =
    (cp, project, module) =>
      records.get(module).map { r =>
        playersAt(cp, project).flatMap(session.record(_, slug, r)).map(_ => r.line).left.map(why => s"failed recording $module: $why")
      }

  /**
   * The person's sign-in at the installation's Keycloak (`CASINO_KEYCLOAK_URL`, else the values' issuer base),
   * in the operators' realm, trusted as the control plane is (`CASINO_KEYCLOAK_CA`, else `ANKKA_CA`); players is
   * reached through the installation's gateway under the same authority.
   */
  def fromEnvironment(issuerBase: String, env: Map[String, String] = sys.env): ModuleRecorder =
    val base = env.get("CASINO_KEYCLOAK_URL").filter(_.nonEmpty).getOrElse(issuerBase).stripSuffix("/")
    DeviceRecorder(s"$base/realms/${Realm.OperatorsRealm}", DeviceRecorder.http(env.get("CASINO_KEYCLOAK_CA").orElse(env.get("ANKKA_CA"))))

/**
 * The device authorisation grant (RFC 8628) through `casino-cli`: the code asked for, the address and code
 * printed, the token endpoint polled at the interval Keycloak gives (five seconds more after `slow_down`)
 * until the person signs in, denies it or the code lapses. The access token is refreshed with its refresh
 * token when it is within 30 seconds of lapsing, as an apply waits on services for minutes.
 */
final class DeviceRecorder(issuer: String, http: DeviceRecorder.Http, sleep: Long => Unit = Thread.sleep(_),
    now: () => Long = () => System.currentTimeMillis()) extends ModuleRecorder:
  import DeviceRecorder.*

  private val mapper = ObjectMapper()
  private val tokenUrl = s"$issuer/protocol/openid-connect/token"
  private val deviceUrl = s"$issuer/protocol/openid-connect/auth/device"

  /** An answer's `error`, when it is JSON that has one. */
  private def errorOf(text: String): Option[String] =
    Try(mapper.readTree(text)).toOption.filter(_ != null).map(_.path("error").asText()).filter(_.nonEmpty)

  private def post(url: String, form: (String, String)*): Either[String, (Int, com.fasterxml.jackson.databind.JsonNode)] =
    val body = form.map((k, v) => s"${enc(k)}=${enc(v)}").mkString("&")
    http(Request("POST", url, Vector("Content-Type" -> "application/x-www-form-urlencoded"), body)).flatMap { (status, text) =>
      Try(mapper.readTree(text)).toOption.filter(_ != null).map(status -> _).toRight(s"Keycloak answered $status with no JSON: ${text.take(200)}")
    }

  def signIn(out: Output): Either[String, ModuleRecorder.Session] =
    for
      asked <- http(Request("POST", deviceUrl,
                 Vector("Content-Type" -> "application/x-www-form-urlencoded"), s"client_id=${enc(Realm.CliClient)}&scope=openid"))
      code  <- asked match
                 case (200, text) =>
                   Try(mapper.readTree(text)).toOption.filter(n => n != null && n.isObject).toRight(s"Keycloak answered 200 with no JSON: ${text.take(200)}")
                 // Keycloak's answers when the realm, or the client in it, is not there; any other 404 (a wrong
                 // CASINO_KEYCLOAK_URL, a proxy's own) is refused as it came, naming the address asked
                 case (404, text) if errorOf(text).contains("Realm does not exist") => Left(ModuleRecorder.NoCliClient)
                 case (404, text) => Left(s"Keycloak refused ${Realm.CliClient}'s device code at $deviceUrl (404): ${text.take(200)}")
                 case (401, text) if errorOf(text).contains("invalid_client") => Left(ModuleRecorder.NoCliClient)
                 case (status, text) => Left(s"Keycloak refused ${Realm.CliClient}'s device code ($status): ${text.take(200)}")
      tokens <- {
        val user    = code.path("user_code").asText()
        val address = Option(code.path("verification_uri_complete").asText(null)).filter(_.nonEmpty).getOrElse(code.path("verification_uri").asText())
        out.line(s"sign in at $address (the code $user) to record the modules applied: waiting")
        poll(code.path("device_code").asText(), code.path("interval").asLong(5) * 1000, now() + code.path("expires_in").asLong(600) * 1000)
      }
    yield Signed(tokens)

  @scala.annotation.tailrec
  private def poll(deviceCode: String, interval: Long, deadline: Long): Either[String, Tokens] =
    if now() > deadline then Left("the code expired before the sign-in")
    else
      sleep(interval)
      post(tokenUrl, "grant_type" -> DeviceGrant, "device_code" -> deviceCode, "client_id" -> Realm.CliClient) match
        case Left(why) => Left(why)
        case Right((200, t)) => Right(tokensOf(t))
        case Right((status, t)) =>
          t.path("error").asText() match
            case "authorization_pending" => poll(deviceCode, interval, deadline)
            case "slow_down"             => poll(deviceCode, interval + 5000, deadline)
            case "access_denied"         => Left("the sign-in was denied (access_denied)")
            case "expired_token"         => Left("the code expired before the sign-in (expired_token)")
            case other                   => Left(s"Keycloak answered $status: ${Option(other).filter(_.nonEmpty).getOrElse(t.toString.take(200))}")

  private def tokensOf(t: com.fasterxml.jackson.databind.JsonNode): Tokens =
    Tokens(t.path("access_token").asText(), Option(t.path("refresh_token").asText(null)).filter(_.nonEmpty),
      now() + t.path("expires_in").asLong(300) * 1000)

  /** The session: its tokens in memory only. */
  private final class Signed(initial: Tokens) extends ModuleRecorder.Session:
    private var tokens = initial

    private def current(): Either[String, String] =
      if now() < tokens.lapsesAt - RefreshMargin then Right(tokens.access)
      else tokens.refresh match
        case None => Left("the sign-in lapsed and Keycloak gave no refresh token: apply again")
        case Some(refresh) =>
          post(tokenUrl, "grant_type" -> "refresh_token", "refresh_token" -> refresh, "client_id" -> Realm.CliClient).flatMap {
            case (200, t)    => tokens = tokensOf(t); Right(tokens.access)
            case (status, t) => Left(s"the sign-in could not be renewed ($status): ${t.path("error").asText()}")
          }

    def record(players: String, slug: String, record: ModuleRecorder.Record): Either[String, Unit] =
      val body = mapper.createObjectNode().put("module", record.module).put("change", record.change).put("version", record.version)
      for
        access <- current()
        answer <- http(Request("POST", s"${players.stripSuffix("/")}/v1/casino/brands/$slug/modules/changes",
                    Vector("Content-Type" -> "application/json", "Authorization" -> s"Bearer $access"), mapper.writeValueAsString(body)))
        _      <- Either.cond(answer._1 == 202, (), s"players answered ${answer._1}: ${answer._2.take(200)}")
      yield ()

object DeviceRecorder:
  final case class Request(method: String, url: String, headers: Vector[(String, String)], body: String)

  /** One exchange: the status and body, or why there was no answer. */
  type Http = Request => Either[String, (Int, String)]

  private final case class Tokens(access: String, refresh: Option[String], lapsesAt: Long)

  val DeviceGrant = "urn:ietf:params:oauth:grant-type:device_code"

  /** A token this close to lapsing is refreshed before a call. */
  private val RefreshMargin = 30_000L

  private def enc(s: String) = java.net.URLEncoder.encode(s, UTF_8)

  /** Exchanges over HTTPS, trusting `ca` beside the system's authorities. */
  def http(ca: Option[String]): Http =
    val builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
    ca.foreach(path => builder.sslContext(HttpControlPlane.trusting(path)))
    val client = builder.build()
    r =>
      Try {
        val b = HttpRequest.newBuilder(URI.create(r.url)).timeout(Duration.ofSeconds(30))
          .method(r.method, HttpRequest.BodyPublishers.ofString(r.body))
        r.headers.foreach((k, v) => b.header(k, v))
        val response = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
        response.statusCode -> response.body
      }.toEither.left.map(e => s"${r.url} could not be reached: ${Option(e.getMessage).getOrElse(e.getClass.getSimpleName)}")

/**
 * A recorder held in memory for the tests: the person signed in at once (or refused with `signIn`), each record
 * kept with players' address, the token, and how many control plane writes came before it; a module in `refuse`
 * is refused with its text. Given `realms`, the sign-in is refused as Keycloak's device endpoint refuses it when
 * the operators' realm there holds no `casino-cli`.
 */
final class InMemoryRecorder(writes: () => Int, refuse: Map[String, String] = Map.empty, signs: Either[String, Unit] = Right(()),
    realms: Option[InMemoryRealms] = None) extends ModuleRecorder:
  import InMemoryRecorder.*

  private val signIns = mutable.ArrayBuffer.empty[Int]
  private val records = mutable.ArrayBuffer.empty[Recorded]

  /** For each sign-in, how many control plane writes came before it. */
  def signedInAfter: Vector[Int] = signIns.toVector
  def recorded: Vector[Recorded] = records.toVector

  def signIn(out: Output): Either[String, ModuleRecorder.Session] =
    val client = realms.forall(_.clients.contains(Realm.OperatorsRealm -> Realm.CliClient))
    signs.flatMap(_ => Either.cond(client, (), ModuleRecorder.NoCliClient)).map { _ =>
      signIns += writes()
      new ModuleRecorder.Session:
        def record(players: String, slug: String, record: ModuleRecorder.Record): Either[String, Unit] =
          refuse.get(record.module).toLeft {
            records += Recorded(slug, players, Token, record, writes())
            ()
          }
    }

object InMemoryRecorder:
  val Token = "operator-token"

  final case class Recorded(slug: String, players: String, token: String, record: ModuleRecorder.Record, writesBefore: Int)

  def apply(): InMemoryRecorder = new InMemoryRecorder(() => 0)

  def apply(cp: InMemoryControlPlane, refuse: Map[String, String] = Map.empty, signIn: Either[String, Unit] = Right(()),
      realms: Option[InMemoryRealms] = None): InMemoryRecorder =
    new InMemoryRecorder(() => cp.writes.size, refuse, signIn, realms)

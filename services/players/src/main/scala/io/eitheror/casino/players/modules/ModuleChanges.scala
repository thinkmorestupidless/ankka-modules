package io.eitheror.casino.players.modules

import com.thinkmorestupidless.ankka.core.{ComponentId, Metadata, Serializer}
import com.thinkmorestupidless.ankka.sdk.*
import io.eitheror.casino.contract.Layout
import io.eitheror.casino.contract.facts.{ModuleChange, PlatformModules}
import io.eitheror.casino.players.{Json, PlayersCodecs}
import io.eitheror.casino.players.Json.*

import java.time.Instant

/**
 * A module applied or moved from the brand's version lock (spec 029 R7, contracts/modules-route.md):
 * the modules tool calls `POST …/modules/changes` as the operator who applied it, and the change is a
 * fact on the brand's `platform.modules`, as the agent's are. A route cannot publish, so each change
 * is an event of the module's [[ModuleRecords]] and [[ModuleChangesPublisher]] publishes it.
 */
object ModuleChanges:

  /** What the body says: one module, `applied` or `moved`, at a version. The actor is never the body's. */
  final case class Change(module: String, change: String, version: String)

  val Changes: Vector[String] = Vector("applied", "moved")

  private val ReleaseForm = "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)".r
  private val BuildForm   = "0\\.0\\.0-t[0-9]+-[0-9]+".r

  /** `<major>.<minor>.<patch>`, or a test run's build `0.0.0-t<run>-<attempt>` (spec 029 R10). */
  def isVersion(text: String): Boolean = ReleaseForm.matches(text) || BuildForm.matches(text)

  /** The body read, or the field refused and why. */
  def read(text: String): Either[(String, String), Change] =
    val body = Json.parse(text).filter(_.isObject).getOrElse(Json.obj())
    val modules = Layout.Modules.map(_.name)
    for
      module  <- body.text("module").filter(modules.contains)
                   .toRight("module" -> s"module is not a module of the contract (${modules.mkString(", ")})")
      change  <- body.text("change").filter(Changes.contains)
                   .toRight("change" -> s"change is not ${Changes.mkString(" or ")}")
      version <- body.text("version").filter(isVersion)
                   .toRight("version" -> "version is not <major>.<minor>.<patch> or a build 0.0.0-t<run>-<attempt>")
    yield Change(module, change, version)

/** How many changes a module has recorded: the events are the history the publisher reads. */
final case class ModuleRecordsState(recorded: Long = 0L)

/** One module's changes from a version lock, keyed by the module. Every record is kept: a repeat publishes again. */
final class ModuleRecords(@scala.annotation.unused context: EventSourcedEntityContext)
    extends EventSourcedEntity[ModuleRecordsState, ModuleRecords.Recorded]:

  def emptyState: ModuleRecordsState = ModuleRecordsState()

  def applyEvent(event: ModuleRecords.Recorded): ModuleRecordsState = currentState.copy(recorded = currentState.recorded + 1)

  def record(c: ModuleRecords.Record): Effect[ModuleRecordsState] =
    effects.persist(ModuleRecords.Recorded(c.change, c.version, c.actor, c.at)).thenReply(identity)

  def get: ReadOnlyEffect[ModuleRecordsState] = effects.reply(currentState)

object ModuleRecords
    extends EventSourcedEntity.Companion[ModuleRecords, ModuleRecordsState, ModuleRecords.Recorded](
      componentId = ComponentId("module-records"),
      stateSerializer = PlayersCodecs.serializer[ModuleRecordsState]("module-records-state"),
      eventSerializer = PlayersCodecs.serializer[ModuleRecords.Recorded]("module-recorded")
    ):

  /** A change recorded: `applied` or `moved`, at `version`, by the operator's subject, when `players` received it. */
  final case class Recorded(change: String, version: String, actor: String, at: Instant)
  final case class Record(change: String, version: String, actor: String, at: Instant)

  given Serializer[ModuleRecordsState] = PlayersCodecs.serializer[ModuleRecordsState]("module-records-reply")
  given Serializer[Record]             = PlayersCodecs.serializer[Record]("record-module")

  def create(context: EventSourcedEntityContext) = new ModuleRecords(context)

  val record = command("record")(_.record)
  val get    = query("get")(_.get)

/** Each recorded change as a `ModuleChange` on `platform.modules`, keyed by the module, with no channel. */
final class ModuleChangesPublisher extends Consumer[ModuleRecords.Recorded, ModuleChange]:
  def onMessage(e: ModuleRecords.Recorded): Effect =
    val module = messageContext.subject
    val fact   = ModuleChange(module, e.change, Some(e.version), None, e.actor, e.at)
    effects.produceAll(Seq(effects.message(fact).withKey(module)
      .withMetadata(Metadata.empty.set("ce-id", s"module/$module/${messageContext.sequenceNumber}"))))

object ModuleChangesPublisher
    extends Consumer.Companion[ModuleChangesPublisher, ModuleRecords.Recorded, ModuleChange](
      ComponentId("module-changes-publisher"), ChangeSource.eventsOf(ModuleRecords)):
  override val outputSerializer: Option[Serializer[ModuleChange]] = Some(PlatformModules.serializer)
  override val produceTo: Option[String]                          = Some(PlatformModules.name)
  // the topic's contract, which the project declares: ankka refuses a publisher that names none
  override val produces: Option[Publication] = Some(Publication(PlatformModules.name, Some(PlatformModules.contract), None))
  def create(ctx: ConsumerContext) = new ModuleChangesPublisher

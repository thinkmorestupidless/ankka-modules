package io.eitheror.casino.players.modules

import com.thinkmorestupidless.ankka.testkit.{ConsumerTestKit, EventSourcedTestKit, LogCapturing}
import io.eitheror.casino.contract.facts.ModuleChange
import io.eitheror.casino.players.Json

import java.time.Instant

/** Spec 029 contracts/modules-route.md: a module applied or moved from a version lock, read and published. */
class ModuleChangesSuite extends munit.FunSuite with LogCapturing with io.eitheror.casino.players.it.Held:

  private val at = Instant.parse("2026-12-06T10:00:00Z")

  private def read(fields: (String, Any)*) = ModuleChanges.read(Json.render(Json.obj(fields*)))

  test("a module of the contract, applied or moved, at a release or a build, is read") {
    assertEquals(read("module" -> "casino", "change" -> "applied", "version" -> "0.4.0"), Right(ModuleChanges.Change("casino", "applied", "0.4.0")))
    assertEquals(read("module" -> "core", "change" -> "moved", "version" -> "10.0.12"), Right(ModuleChanges.Change("core", "moved", "10.0.12")))
    assertEquals(read("module" -> "core", "change" -> "moved", "version" -> "0.0.0-t123-2"), Right(ModuleChanges.Change("core", "moved", "0.0.0-t123-2")))
  }

  test("each field is refused by name: a module the contract does not know, another change, a version that is neither a release nor a build") {
    val cases = Vector(
      read("change" -> "applied", "version" -> "0.4.0")                          -> "module",
      read("module" -> "nope", "change" -> "applied", "version" -> "0.4.0")      -> "module",
      read("module" -> "casino", "version" -> "0.4.0")                           -> "change",
      read("module" -> "casino", "change" -> "enabled", "version" -> "0.4.0")    -> "change",
      read("module" -> "casino", "change" -> "applied")                          -> "version",
      read("module" -> "casino", "change" -> "applied", "version" -> "0.4")      -> "version",
      read("module" -> "casino", "change" -> "applied", "version" -> "v0.4.0")   -> "version",
      read("module" -> "casino", "change" -> "applied", "version" -> "01.4.0")   -> "version",
      read("module" -> "casino", "change" -> "applied", "version" -> "0.0.0-t1") -> "version"
    )
    cases.foreach((got, field) => assertEquals(got.left.map(_._1), Left(field), got.toString))
    assertEquals(ModuleChanges.read("[]").left.map(_._1), Left("module"))
    assertEquals(ModuleChanges.read("not json").left.map(_._1), Left("module"))
  }

  test("the entity records every change it is given, a repeat included: the topic is a history") {
    val kit = EventSourcedTestKit.of(ModuleRecords, "casino")
    assert(kit.call(ModuleRecords.record)(ModuleRecords.Record("applied", "0.3.0", "op-1", at)).persisted)
    assert(kit.call(ModuleRecords.record)(ModuleRecords.Record("moved", "0.4.0", "op-1", at.plusSeconds(1))).persisted)
    assert(kit.call(ModuleRecords.record)(ModuleRecords.Record("moved", "0.4.0", "op-1", at.plusSeconds(2))).persisted)
    assertEquals(kit.currentState.recorded, 3L)
  }

  test("each record is one fact on platform.modules, keyed by the module, the operator its actor, no channel") {
    val out = ConsumerTestKit.of(ModuleChangesPublisher)
      .onMessage(ModuleRecords.Recorded("moved", "0.4.0", "op-7", at), subject = "casino", sequenceNumber = 2)
    assertEquals(out.payloads, Vector(ModuleChange("casino", "moved", Some("0.4.0"), None, "op-7", at)))
    assertEquals(out.recordKeys, Vector(Some("casino")))
    assertEquals(out.messages.head.metadata.get("ce-id"), Some("module/casino/2"))
  }

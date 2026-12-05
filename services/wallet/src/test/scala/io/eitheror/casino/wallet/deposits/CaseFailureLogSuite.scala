package io.eitheror.casino.wallet.deposits

import ch.qos.logback.classic.{Level, Logger, LoggerContext}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

import scala.jdk.CollectionConverters.*

/** A deposit case not opened is a warning, and an error from `CaseErrorFromAttempt` on (review of 034). */
class CaseFailureLogSuite extends munit.FunSuite:

  private val logger   = LoggerFactory.getLogger(classOf[DepositWorkflow]).asInstanceOf[Logger]
  private val appender = ListAppender[ILoggingEvent]()

  override def beforeAll(): Unit =
    appender.setContext(LoggerFactory.getILoggerFactory.asInstanceOf[LoggerContext])
    appender.start()
    logger.addAppender(appender)

  override def afterAll(): Unit = logger.detachAppender(appender): Unit

  test("each failure names the payment, the attempt and the status; a warning until the threshold, an error from it"):
    appender.list.clear()
    DepositWorkflow.logCaseFailure("pay-1", DepositWorkflow.CaseErrorFromAttempt - 1, "status 404")
    DepositWorkflow.logCaseFailure("pay-1", DepositWorkflow.CaseErrorFromAttempt, "status 403")
    val events = appender.list.asScala.toVector
    assertEquals(events.map(_.getLevel), Vector(Level.WARN, Level.ERROR))
    assert(events.head.getFormattedMessage.contains("pay-1") && events.head.getFormattedMessage.contains("attempt 9")
      && events.head.getFormattedMessage.contains("404"), events.head.getFormattedMessage)
    assert(events(1).getFormattedMessage.contains("attempt 10") && events(1).getFormattedMessage.contains("403"))

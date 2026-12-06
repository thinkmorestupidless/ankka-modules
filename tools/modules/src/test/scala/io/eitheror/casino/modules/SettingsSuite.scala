package io.eitheror.casino.modules

import java.nio.file.Path

/** Research R9 and R10: what an installation's settings may hold, and the one test mark (spec 029 FR-016, FR-019). */
class SettingsSuite extends munit.FunSuite:

  private val source = Path.of("/installations/example/casino/settings.env")

  private def installation(lines: (String, String)*): Installation = Installation("example", lines.toMap, source)

  private val casino = Vector(
    "INSTALLATION" -> "example", "ORGANIZATION" -> "eitheror", "KEYCLOAK_HOSTNAME" -> "auth.example.test",
    "KEYCLOAK_ISSUER_BASE" -> "https://auth.example.test", "KEYCLOAK_JWKS_BASE" -> "http://keycloak.svc",
    "PLAYER_SITE_BASE" -> "example.test", "PSP_GATEWAY_PUBLIC_URL" -> "https://psp.example.test",
    "GIGADAT_BASE_URL" -> "https://gigadat.test", "GIGADAT_WEBHOOK_SOURCE_IPS" -> "10.0.0.1", "EDGE_PROTECTION" -> "cloud-armor",
    "TEST_INSTALLATION" -> "true", "VENDOR_URL" -> "", "INGEST_URL" -> "https://ingest.example.test", "SOMETHING_NEW_URL" -> "https://new.test")

  test("the casino's own settings are accepted") {
    assertEquals(Settings.check(installation(casino*)), Vector.empty)
  }

  for key <- Vector("CLOUD_PROVIDER", "CLOUD_ACCOUNT", "CLOUD_LOCATION", "SECRET_BACKEND", "OBJECT_STORE", "OTLP_ENDPOINT") do
    test(s"$key is refused: the platform's own overlay sets it and nothing here reads it") {
      assertEquals(Settings.check(installation((casino :+ (key -> ""))*)).map(_.toString),
        Vector(s"$source: $key: set by the platform's own overlay and read by nothing here"))
    }

  test("TRUST_TEST_ADDRESS is refused naming its new name") {
    assertEquals(Settings.check(installation((casino :+ ("TRUST_TEST_ADDRESS" -> "true"))*)).map(_.toString),
      Vector(s"$source: TRUST_TEST_ADDRESS: renamed TEST_INSTALLATION (spec 029 FR-019)"))
  }

  test("every refused line is named, in one order") {
    val refused = Settings.check(installation("INSTALLATION" -> "example", "TRUST_TEST_ADDRESS" -> "true", "OTLP_ENDPOINT" -> "", "CLOUD_PROVIDER" -> "gcp"))
    assertEquals(refused.map(_.key), Vector("CLOUD_PROVIDER", "OTLP_ENDPOINT", "TRUST_TEST_ADDRESS"))
  }

  test("TEST_INSTALLATION=true marks an installation for tests; anything else does not") {
    assert(installation("TEST_INSTALLATION" -> "true").testMarked)
    assert(!installation("TEST_INSTALLATION" -> "false").testMarked)
    assert(!installation().testMarked)
    // the old name marks nothing: it is refused instead
    assert(!installation("TRUST_TEST_ADDRESS" -> "true").testMarked)
  }

  test("ORGANIZATION names the organisation the installation's projects are made in") {
    assertEquals(installation("ORGANIZATION" -> "eitheror").organization, Some("eitheror"))
    assertEquals(installation("ORGANIZATION" -> " ").organization, None)
    assertEquals(installation().organization, None)
  }

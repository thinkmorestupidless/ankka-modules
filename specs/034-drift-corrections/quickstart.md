# Quickstart: proving the corrections

Every command below runs with `export CASINO_VERSION=0.2.0-034-SNAPSHOT`: other checkouts publish
the shared `0.2.0-SNAPSHOT`, and every build (the root and each service) reads the variable.

Prerequisites: `sbt contract/publishLocal` (the contract changes first), Docker for the
integration kits, `npm ci` for the SDK and backoffice. Nothing here needs kind or the original.

## 1. The contract and the scan

```bash
just test                      # CallerAddressSuite, RoutesSuite, AccessFeatures, ServiceRouteScan
```

Expected: the scan lists no site; before the ACL changes it lists 24.

## 2. Each service, at its three levels

```bash
for s in merchant psp-gateway wallet responsible-gambling game-provider rewards players ingest \
         attribution game-provider-simulator; do just service $s test; done
just service merchant "IntegrationTest/testOnly *DepositWorkflowSuite"     # late capture, abandon
just service rewards  "IntegrationTest/testOnly *ClockSuite"               # stop between finalise and pay
just service wallet   "IntegrationTest/testOnly *ResponsibleGamblingItSuite *RouteFeatures"
```

Expected, among the rest: a capture after `FAILED` credits once and the read shows what it
superseded; a reward finalised with the wallet step unwired is paid once the service is wired; the
wallet's service routes answer `403` to `Service(brand, "backoffice")` and `"player-site"`.

## 3. The tool

```bash
just modules render goldvibe                         # CASINO_TRUST_TEST_IP_HEADER on players
just test                                            # ManifestFeatures: the two new refusals; RealmSuite
```

## 4. The player SDK, the site and the backoffice

```bash
just player-sdk-generate && just player-sdk-test     # shapes carry abandonedAt and superseded*
just player-site-features
just backoffice-test && just backoffice-features     # the credit-or-refuse choice; the case fields
just features                                        # 0 findings
```

### Applying to a brand: the order

**Rewards before or with game-provider.** game-provider now answers a free-rounds grant `finished`
(FR-006). A rewards service that does not know the word reads it as an error and, during a create's
poll, cancels the reward `provider_failed` (research R8). Apply rewards first, or both in the same
apply; never game-provider alone.

**Responsible-gambling before or with the wallet.** A wallet built here reads a responsible gambling
that does not answer `captured` as one that says credit, so a deposit captured over a limit would be
credited, and its case refused until responsible gambling is applied.

## 5. On an installation, before real money (needs Trevor)

1. **The edge's forwarded entries.** Send one request to a public route from a known address and
   read what `players` records as the session's address (or what `psp-stub` is sent as the
   customer address). It must be the sender's. If it is a load balancer's, stop: configure no
   source address and apply no real-money brand until ankka's edge is given its trusted hop count
   (research R12, R4).
2. **The realm.** `ankka casino realm <slug>` for one brand; read the `eitheror` realm: brute-force
   protection on, events kept ninety days. Run it again: it reports nothing to do.
3. **Gigadat's source addresses.** Set `GIGADAT_WEBHOOK_SOURCE_IPS` from Gigadat's published
   ranges only after step 1 holds.

## 6. Follow-ups this build does not make

Retaking merchant's and psp-gateway's recordings at `3eac7e33a` (needs the original run locally);
the issues on ankka and ankka-vendor (research.md, *Follow-ups*).

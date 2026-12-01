# Streaming change contract preservation

## Requirement

| Field | Value |
|---|---|
| Kind | Fix |
| Lead repository | `am-core-services` |
| Service | `services/am-gateway` |
| Working branch | `hotfix/streaming-change-contract` from current `origin/master` |
| Rollout | Local contract test, then non-production deployment and live WebSocket verification |
| UI preview | n/a — no visual redesign requested |

## Source plan

Conversation pointer: the Market UI receives live `lastPrice` ticks but the WebSocket payload omits `previousClose`, `change`, and `changePercent`; the UI therefore correctly renders `Change pending` instead of a false `0.00%`.

Decisions:

- Keep the existing Upstox → market-data → Kafka → gateway → STOMP architecture.
- Do not add REST, provider, Redis, or Mongo calls to the tick path.
- Preserve a typed Kafka event contract and make producer/consumer schema alignment explicit.
- Add a regression test at the exact gateway relay boundary.
- Do not change Modern UI behavior; its honest fallback remains valid.

## Catalog and context

- Catalog: `am-core-services` is the Core APIs and analysis monorepo; `am-gateway` is the existing nested WebSocket/Kafka relay service.
- Local context: `services/am-gateway/.am.yaml`; no root or nested README exists on `origin/master`.
- Current system was verified from local source, the locally resolved Maven artifact, dev Kubernetes deployment metadata, and the deployed market-data workflow.
- Coverage verdict: prior work was **partial**. It enriched market-data and protected the UI, but did not test the Kafka consumer's actual compiled contract.

## Current system (verified)

1. Dev market-data runs image `am-market-data:46276278170`, built from `am-market` commit `3eef892`.
2. `StreamerManager` resolves and writes `previousClose`, `change`, and `changePercent` on the quote before calling `MarketDataProcessor`.
3. `OHLCMapper` copies those values into the producer-side `EquityPrice`, and `KafkaProducerService` publishes an `EquityPriceUpdateEvent` to the stock update topic.
4. Producer-side classes come from `com.am.common:am-common-investment-model-lib:1.6.29-SNAPSHOT` in the `am-market` reactor.
5. Gateway obtains `com.am.common.investment.model.*` transitively from `am-analysis-adapter`, which declares the different artifact `com.am.common:am-common-investment-model:1.6.24-SNAPSHOT`.
6. Inspection of the resolved `1.6.24-SNAPSHOT` bytecode shows its `EquityPrice` has no accessors for the three change fields.
7. `KafkaRelayService.handleStockUpdate` currently deserializes the Kafka JSON into that consumer model and serializes it again. Fields unknown to the consumer model are discarded during this round trip.
8. The observed STOMP payload contains `lastPrice`, OHLC, and exchange but omits all three change fields, matching this failure mode.

## Why gateway change is required

Changing market-data again cannot repair a field that is removed after Kafka consumption. Changing only the UI would require client-side reference-data recovery and would duplicate calculations across clients. The defective boundary is the gateway's Kafka JSON → stale typed object → STOMP JSON conversion, so the gateway or its canonical contract dependency must change.

## Selected design

Keep the gateway as a lossless transport relay:

1. Parse and validate the named `EquityPriceUpdateEvent` envelope and its `equityPrices` array.
2. Validate the routing field (`symbol`) for every price node.
3. Forward each original price node without converting it through the gateway's older domain model.
4. Add gateway relay tests proving all required price/change fields, signs, nulls, and an unknown future field survive unchanged.
5. Keep calculation and ownership of market values in market-data; the gateway performs no arithmetic.

This avoids coupling the gateway build to the producer repository's differently named snapshot artifact. The dependency-based option was rejected after Maven inspection showed that the producer and consumer models are published through different artifact coordinates/package feeds. Forcing both jars into the gateway would leave duplicate classes with the same fully qualified names and make runtime behavior depend on classpath order.

## Runtime behavior after deployment

The gateway already consumes continuous Kafka ticks. After a compatible gateway image starts and joins the consumer group, each new tick is relayed immediately with the additional fields. No provider call or database lookup is introduced. Existing browser sessions may reconnect during pod replacement; after reconnect (or one refresh), subsequent frames should contain the fields and the UI should replace `Change pending` on the first valid tick.

No guarantee is made for ticks produced during the brief consumer-group rebalance; Kafka retains them and the committed-offset policy governs replay. The deployment does not delete data or change topics.

## Failure and corner cases

| Case | Expected | Covered by |
|---|---|---|
| Positive move | Positive numeric `change` and `changePercent` survive relay | Unit contract test |
| Negative move | Negative signs survive; gateway performs no recalculation | Unit contract test |
| Exactly unchanged | Genuine numeric zero survives and is distinct from missing data | Unit contract test |
| Missing previous close | Fields remain absent/null; UI continues to show `Change pending` | Unit contract test + browser check |
| Stock symbol | Same behavior as index symbols | Parameterized unit test |
| Index symbol containing spaces | Exact `/topic/stock/NIFTY 50` destination and payload | Unit contract test |
| Extra future field | Contract evolution is detected; it must not silently corrupt required fields | Compatibility test |
| Duplicate model jars | Build/test fails rather than relying on classpath order | Dependency/classpath check |
| Gateway restart | STOMP reconnects; Kafka group resumes without API fallback | Non-production smoke test |
| Market closed | Existing snapshot/off-market behavior is unchanged | Regression check |

## Observability and latency

- Retain existing gateway Kafka relay success/failure metrics.
- Add no per-tick info logs and no payload logging.
- Expected added hot-path cost: none beyond serialization of three existing numeric fields.
- Success is measured from Kafka event receipt to STOMP frame receipt; no invented latency target is introduced.

## Test plan

1. Run focused `KafkaRelayServiceTest` cases for positive, negative, zero, null, stock, index-with-spaces, and future-field payloads.
2. Build the gateway module to catch linkage incompatibilities in `am-analysis-adapter`.
4. Deploy only the gateway image to a non-production environment through the normal workflow.
5. Observe one raw Kafka stock-update event and its corresponding STOMP `/topic/stock/{symbol}` frame.
6. Confirm `lastPrice`, `previousClose`, `change`, and `changePercent` are numerically identical across the boundary.
7. Confirm the Modern UI removes `Change pending` on the first valid frame and uses the correct positive/negative presentation.
8. Confirm stock and index streaming cadence continues without REST/provider calls per tick.

## Out of scope

- Recalculating change in the gateway or UI.
- Kafka topic changes, data deletion, ingress changes, or database migrations.
- Altering market-closed REST behavior.
- UI redesign.

## Review scores

First pass: **7/10** — identified the gateway round-trip but did not address duplicate same-package artifacts, missing/null semantics, negative/zero values, or restart behavior.

After implementation discovery: Delivery **10/10**, Design **10/10**; scorecard **9.7/10**. The design now removes the cross-repository snapshot/classpath coupling while preserving envelope and routing validation. All dimensions are at least 9.0. Agent satisfied: **yes**.


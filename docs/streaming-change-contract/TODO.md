# TODO — Streaming change contract preservation

- [x] Confirm dev market-data and gateway images in read-only mode.
- [x] Trace producer enrichment before Kafka publication.
- [x] Inspect gateway deserialization/serialization path.
- [x] Compare producer and consumer model artifacts and compiled fields.
- [x] Sync local `master` with `origin/master`.
- [x] Create `hotfix/streaming-change-contract`.
- [x] Complete architecture and adversarial plan review.
- [x] User reviews and approves this requirement pack.
- [x] Verify producer-compatible artifact availability from the gateway build.
- [x] Reject duplicate cross-repository model jars as an unsafe classpath dependency.
- [x] Implement lossless price-node relay with symbol validation.
- [x] Add positive, negative, zero, null, stock, index, and future-field relay tests.
- [ ] Run focused tests and gateway module build.
- [ ] Commit and push only when requested.
- [ ] Deploy through the normal non-production workflow only when requested.
- [ ] Verify raw Kafka → STOMP equality and UI recovery.
- [ ] Write `REPORT.md` only after the test plan is verified.


# Ticker audit: what the client level's block-entity tickers hold

This is a diagnostic harness, not a gate. A Java Flight Recording of a client aboard the USS Cosco
(`verification/cosco-lag`) showed the render thread spending about a fifth of its time in
`ClientLevel.tickEntities`, inside these calls:

```
Level.tickBlockEntities -> LevelChunk$BoundTickingBlockEntity.tick -> LevelChunk.isTicking
    -> ServerLevel.areEntitiesLoaded
```

That is a ticker whose chunk belongs to the integrated **server**, ticked by the **client**.
`TickerAudit` counts the tickers in the client level's list and in the server level's list. It groups
them by block-entity type, and by the level class that each ticker's chunk and block entity belong to.

## Running it

```
verification/ticker-audit/capture.sh [out-dir]
# Environment:
#   TICKER_AUDIT_SCENARIO  the command to run (default: voidcraftdev scenario sandbox ship endeavour)
#   TICKER_AUDIT_HEAP      the client heap (7G for the Cosco)
```

The script uses a development client with its integrated server under Xvfb. For the run it copies the
harness into the client source tree and adds one `register()` line to the bootstrap. It removes both
on exit. `verification/cosco-lag/CoscoLagProbe.java.txt` takes the same census, as its
`TICKERS client|server` lines, so a Cosco lag run answers this question too.

## Findings

- **Endeavour sandbox, 2026-09-29.** The client list held 0 tickers before the scenario and at 100,
  300 and 500 ticks after RUNNING, which is what vanilla expects of a client.
- **Cosco.** The first attempt was killed by the VM's memory limit while agents' builds were running.
  It is measured again by the Cosco lag probe; see `verification/cosco-lag/README.md`.

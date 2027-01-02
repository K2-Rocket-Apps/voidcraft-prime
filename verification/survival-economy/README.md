# Survival economy live check

`scripts/survival-economy-smoke.sh` runs [ADR-0196](../../docs/decisions/0196-survival-economy-sell-prices-and-auction-house.md)'s
economy on a dedicated server with two real development clients under Xvfb (`:77` and `:76`, or
`ECON_DISPLAY_A`/`ECON_DISPLAY_B`). `scripts/survival-economy-judge.py` decides it with PASS/FAIL per assertion
from the server's own console answers (`vceconomy balance`, vanilla `clear <player> <item> 0`, `vceconomy
status`), its `voidcraft/economy` trade lines and the clients' logs. The script exits with the judge's exit.

`EconomyWitness.java.txt` is the client half. It is copied into the client source set for the run and removed
afterwards, with the client bootstrap restored. It acts only as a player can: it types commands, clicks slots of
the open chest screen (and shift-clicks the player's own slots into the sell chest), closes screens, and logs the
tooltip the game itself builds for the held stack. The server decides every price and every trade.

What it does, in order:

1. TradeA (Survival) holds 64 sugar cane: the tooltip and `/worth` give the server's price (0.20 cr each, a hand
   price). A opens `/sell`, shift-clicks the whole inventory in and closes it: 12.80 cr, once; the cane is gone.
2. TradeB is refused in Creative, and refused in Survival for bedrock, which is never bought.
3. A lists 10 diamonds with `/ah sell 500`; the operator gives B 1,000 cr; B opens `/ah`, clicks the listing and
   the green pane. A has 512.80 cr, B 500.00 cr, and the 10 diamonds are in B's inventory and not A's.
4. A lists 5 emeralds and takes them back from `/ah mine`.
5. TradeB opens `/sell`, shift-clicks 3 sugar cane and a bedrock in, and is kicked with the chest open: the cane
   sells as the screen closes (0.60 cr) and the bedrock is handed back. Vanilla saved B before it closed the
   screen, so this checks the economy saves B again.
6. A sells 64 wheat and the 5 emeralds with `/sell all` (271.33 cr, 784.13 cr in all), and two seconds later the
   server is killed with `kill -KILL`: no save, no shutdown.
7. The server boots again: the economy opens from the journal with the same fingerprint as before the kill, both
   balances are exactly what they were (A 784.13 cr, B 500.60 cr), nothing A or B sold came back, B still has the
   diamonds and the bedrock, and no trade is left open.

Run nothing else under Gradle meanwhile: the witness is compiled into the shared build outputs. Reports land in
`build/reports/runtime/survival-economy/` (both server logs, both client logs, the journal after the kill and after
the restart, `judge.txt`).

## Runs

2027-01-02, this container (Linux, Xvfb software rendering): 22/22 before the disconnect phase was added. The
disconnect phase failed (20b: the bedrock was lost) before the fix and passed after it; the pull request has each
run's output.

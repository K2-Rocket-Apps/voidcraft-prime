# The Survival economy

Sell anything to the server, trade with other players at your own prices, and see what everything is worth.
Decisions and their reasons are in [ADR-0196](decisions/0196-survival-economy-sell-prices-and-auction-house.md);
the epic is #955.

## For players

Trading is open in Survival only.

| Command | What it does |
|---|---|
| `/sell` | Opens a chest. Put in whatever you want to sell and close it: everything the server buys is sold, and the rest is handed back. |
| `/sell hand` | Sells the stack in your hand. |
| `/sell all` | Sells every stack in your inventory the server buys, except anything that wears (tools, weapons, armour): sell those from your hand or the chest on purpose. |
| `/worth [item]` | The server's price for the held item, or a named one, each and for a stack, and where the price came from (`hand`, `recipe`, `salvage`, `floor`). |
| `/bal [player]` | A balance. |
| `/ah` | The auction house: every listing, 45 a page. Click one, then the green pane, to buy it. |
| `/ah sell <price>` | Lists the held stack at your price for 48 hours (`150`, `2.5k`, `1m`; up to two decimals). |
| `/ah mine` | Your listings. Click one to take it back, or to collect it once it expired. |

Every item's tooltip says what the server pays for it.

The server pays full price for each item up to one mining hour's worth of it a day (see below), then a fifth of
that. A worn tool pays in proportion to the durability it has left. A shulker box or other container must be empty
to be sold: the server buys the box, not what is inside. Players pay each other whatever they agree, and the
server takes nothing from it, so selling to another player is usually worth more.

## How prices are set

Every price follows one number, the **mining hour**: what one hour of normal mining earns when sold to the
server (1,000 cr by default). About eighty raw goods are priced by hand in
[`raw-prices.txt`](../modules/voidcraft-domain/src/main/resources/dev/voidcraft/domain/economy/raw-prices.txt)
by how many of them a normal player gathers in an hour: 17 diamonds, 333 raw iron, 20,000 cobblestone and so on
make one mining hour between them. Everything else is priced from the server's own recipes: an item costs its
cheapest recipe's ingredients plus a bonus of 5 to 9% that differs from item to item, so two things made the same
way (the planks, say) still have their own prices. An item no recipe makes but that turns into a priced one (an
ore block) sells at 90% of that. Anything left sells at the floor, 1/40,000 of a mining hour. A few blocks
nothing in Survival can make (bedrock, command blocks, spawners, budding amethyst, spawn eggs) are never bought.

Ships are priced in mining hours too: a light ship 8, a standard ship 40 (both sold complete), a capital bare
hull 150; supercapital and strategic ships are never sold. The shipyard that sells them is SY2 #816;
`/vceconomy ships` prints the list.

## For operators

`config/voidcraft-economy.properties` (every key optional; an unknown key or a bad value refuses the whole file,
and the economy then stays **closed** rather than paying at prices nobody set):

| Key | Default | Meaning |
|---|---|---|
| `enabled` | `true` | `false` switches the economy off: no commands trade, nothing is written. |
| `mining_hour_credits` | `1000` | The anchor. Doubling it doubles every price, ships included. |
| `daily_allowance_hours` | `1.0` | How much of each item, in mining hours, a player sells at full price each UTC day. |
| `over_allowance_permille` | `200` | What an item pays past the allowance, in thousandths of its price. |
| `max_listings` | `20` | Listings a player may hold. |
| `listing_hours` | `48` | How long a listing stays up. |
| `min_listing_price`, `max_listing_price` | `0.01`, `1000000000` | Listing price range, in credits. |
| `min_trade_interval_ms` | `250` | The least time between one player's trades. |

`/vceconomy` (operator level 3): `status` (open or closed and why, the anchor, how many items sell, listings,
records, open transactions, money in circulation and a fingerprint of the book), `ships`, `price <item>`,
`balance <player>`, `give <player> <amount>`, `take <player> <amount>`, `rederive` (reprice from the loaded
recipes now). Every trade is logged on `voidcraft/economy` with its player, amount and outcome.

### Files

`<world>/voidcraft/economy/journal.log` is the ledger: one checksummed line per record (a sale, a listing, a
purchase, a reclaim, an expiry, an operator adjustment, and each commit or abort). Balances and listings are
rebuilt from it at start. Do not edit it: a line that fails its checksum, anywhere but a last line torn by a
crash, closes the economy and leaves the file exactly as found so it can be repaired by hand. Each player's save
file carries `voidcraft:economy_stamp`, which says which trades that file already includes. Back the journal and
the `playerdata` folder up together.

### What happens in a crash

Each trade is written to the journal and forced to disk before the inventory changes, and committed only once
that player's save file, read back from disk, includes it. On the next start a trade whose player file never
included it is aborted, and one whose file did is committed, so every item and every credit exists once. Items
sitting in an open `/sell` chest when the server dies are lost, as items in a crafting grid are. A player who
leaves or is kicked with the chest open is not a crash: the chest sells and hands back as it closes, and the player
is saved again afterwards, because vanilla saves a leaving player before it closes their screen.

## Verification

- `./gradlew build` runs the pricing, ledger, journal and transaction tests (`PriceDeriverTest`,
  `StandardRawPricesTest`, `SellQuoteTest`, `ShipPricesTest`, `EconomyBookTest`, `FileEconomyJournalTest`,
  `EconomyDeskTest` with its crash matrix, `EconomySettingsTest`, `PlayerFileStampTest`, `EconomyPricePacketTest`)
  and, in `registryTest`, `VanillaPricesRegistrationTest`, which prices vanilla 1.20.1 from its own recipes.
- `scripts/survival-economy-smoke.sh` is the live check with two real clients on a dedicated server, judged by
  `scripts/survival-economy-judge.py`; see [`verification/survival-economy/`](../verification/survival-economy/README.md).

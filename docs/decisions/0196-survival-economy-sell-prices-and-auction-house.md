# ADR-0196. Survival economy: sell prices from one anchor, and an auction house

Proposed for epic #955 (EC1 #956 selling to the server, EC3 #959 player-to-player trade, and the price list
EC2 #958 reads). It is the first code of the credit ledger #381 asks for, scoped to one server.

## Context

No credits existed in code. The owner asked for a Donut SMP style economy: any block or item can be sold to the
server, about fifty raw goods are priced by hand, everything crafted is priced from its recipe plus a small bonus
so no two items come out quite the same, every price hangs off one number (what an hour of normal mining earns),
ships are priced against that same number, and players sell to each other at their own prices on an auction
house while the server pays low, so most money moves between players.

## Decision

**D1. One anchor.** `PriceAnchor` is the *mining hour*: what one hour of normal mining earns when sold to the
server, `mining_hour_credits` in `config/voidcraft-economy.properties`, 1,000 cr by default. Every price is a
fraction or a multiple of it, so changing that one number rescales the whole economy, ships included.

**D2. The hand table prices raw goods only.** `raw-prices.txt` (in `voidcraft-domain`) names about eighty raw
goods (ores, logs, crops, mob drops, rare finds) as `<item or #tag> <how many a normal player gathers in an hour
of doing only that> [share]`; one sells for `share x mining hour / count`. The ten mining goods' shares sum to one
hour, and `StandardRawPricesTest` checks that the basket a mining hour yields sells within 10% of the anchor. The
owner said "about 50"; the table has more because the smithing templates, mob drops and rare finds that no
recipe makes would otherwise all fall to the floor price. A `floor` prices what nothing else reaches, and
`exclude` lines name what nothing in Survival makes (bedrock, command blocks, spawners, budding amethyst and the
rest), which the server never buys. Spawn eggs are excluded by the adapter.

**D3. Everything else is derived, from the server's own recipes.** `PriceDeriver` relaxes the recipe graph the
server loaded (`RecipeReader`: crafting, smelting, stonecutting, smithing): an item costs its cheapest recipe's
ingredients, less the value of what the recipe hands back (a milk bucket's bucket), divided by the output count,
times `1 + bonus`. The bonus is 5.0 to 9.0%, chosen per item by a stable hash of its id (`CraftBonus`), so two
items with the same recipe (the six planks) still differ. An item no recipe makes but one that turns into a
priced item (an ore block that drops raw iron) is *salvage*, 90% of that. A price from salvage can only be a
first price, never lower an existing one, so a cycle cannot spiral. Prices are re-derived after every data-pack
reload, so a server's own recipes are priced by the same rule. Prices are integers in 1/10,000 cr
(`PriceTable.SCALE`); money is whole cents.

**D4. The server pays low, and less for more of the same.** Each item pays full price up to a daily allowance
(one mining hour's worth of that item per player per UTC day by default) and 20% of it after. Worn tools pay in
proportion to durability left. This is what keeps the server a buyer of last resort.

**D5. Players trade at their own prices.** `/ah sell <price>` lists the held stack (its NBT kept) in escrow for 48
hours; a buyer pays the seller in full through the same ledger. The server takes no fee and sets no price. Up to
20 listings a player, 0.01 cr to 1,000,000,000 cr. An expired listing goes to its seller's collection (`/ah mine`).

**D6. Ships are priced in mining hours** (`ShipPrices`, the list EC2 #958 proposed): light 8 h and standard 40 h,
sold complete; capital 150 h, sold as a bare hull; supercapital and strategic never sold. Only the price list is
built here; the shipyard's order flow is SY2 #816.

**D7. One transaction protocol for every trade.** `EconomyDesk` runs each trade on the server thread as: the
server prices it and checks it against the book; a `Begin` record is appended to the journal
(`<world>/voidcraft/economy/journal.log`) and forced to disk; the inventory is changed; the player's data is
stamped with the transaction's sequence number (the `voidcraft:economy_stamp` attachment, persistent and copied
on death); that player's data is saved at once; and the save hook reads the stamp *back from the file on disk*
(forcing it first) and commits what it covers. A crash before the save leaves a player file without the change
and without the stamp, so the open transaction is aborted when they are next loaded; a crash after it leaves
both, so it commits. Vanilla catches a failed player save and its file replace gives up quietly, which is why the
hook trusts nothing but the file it reads back. A change that throws aborts at once. One open transaction per
player; a sequence number is never reused; every trade carries an idempotency key; balances never go negative;
a pending purchase holds the buyer's funds. The journal's lines carry a CRC-32; a torn last line (a crash mid
write) is dropped, and a corrupt middle or a newer version leaves the file as found and the economy **closed**,
refusing every trade, rather than rebuilding balances from part of a journal. A settings file that is refused
keeps it closed too.

**D8. Layering.** Prices, the book and the journal records are domain; the desk is application; the file journal
is persistence; recipes, menus, commands, the stamp and the save hook are the Fabric adapter; `EconomyHost` wires
them in bootstrap. Menus are vanilla chest screens driven from the server, so a client needs nothing of its own
to trade, and sends only commands and slot clicks; the display menus swallow every click. Prices reach clients on
`voidcraft:economy_prices` for tooltips only.

## Consequences

- Two mixins: `PlayerDataStorageEconomyMixin` (after the file replace in `PlayerDataStorage.save`) and
  `PlayerListEconomySaveMixin` (saves one player). Both are in the ship-engine and obfuscation inventories.
- Items in an open `/sell` chest are in no save file, as a vanilla crafting grid's are: a crash while the chest is
  open loses them. Closing it sells and hands back at once.
- Trading is open to Survival players only.
- Lumen gets no tool: no console sends or reads any of this; it is a player's own inventory and wallet.
- Not built: `/pay`, a shipyard order flow (SY2 #816), station markets (#400), alt-account limits beyond the
  per-player daily allowance. The epic's abuse review is still owed.

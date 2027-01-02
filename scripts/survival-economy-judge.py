#!/usr/bin/env python3
"""Judge scripts/survival-economy-smoke.sh from the server and client logs it saved (ADR-0196).

Exit 0 only when every assertion holds. The amounts follow from the hand table at the default mining hour of
1,000 cr: sugar cane 1,000 x 0.5 / 2,500 = 0.20 cr, emerald 1,000 / 20 = 50 cr, wheat 1,000 x 0.5 / 1,500 =
0.3333 cr, so 64 sugar cane pay 12.80 cr, 5 emeralds 250.00 cr and 64 wheat 21.33 cr (rounded down to the cent).
"""

import re
import sys
from pathlib import Path


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def between(text: str, start: str, end: str | None = None) -> str:
    at = text.find(start)
    if at < 0:
        return ""
    rest = text[at:]
    if end:
        stop = rest.find(end)
        if stop >= 0:
            return rest[:stop]
    return rest


def balances(text: str, name: str) -> list[str]:
    return re.findall(rf"\b{name}: ([0-9,]+\.[0-9]{{2}}) cr", text)


def found(text: str, name: str, count: int) -> bool:
    return re.search(rf"Found {count} matching item\(s\) on player {name}", text) is not None


def none_found(text: str, name: str) -> bool:
    return f"No items were found on player {name}" in text


def fingerprints(text: str) -> list[str]:
    return re.findall(r"fingerprint ([0-9a-f]{16})\b", text)


def main() -> int:
    report = Path(sys.argv[1] if len(sys.argv) > 1 else "build/reports/runtime/survival-economy")
    boot1 = read(report / "boot1.log")
    boot2 = read(report / "boot2.log")
    client_a = read(report / "client-a.log")
    client_b = read(report / "client-b.log")
    summary = read(report / "summary.txt")
    journal = read(report / "journal-after-restart.log")
    a, b = "TradeA", "TradeB"

    sell_chest = between(boot1, "MARKER-sell-chest", "MARKER-refusals")
    refusals = between(boot1, "MARKER-refusals", "MARKER-auction")
    auction = between(boot1, "MARKER-auction", "MARKER-reclaim")
    reclaim = between(boot1, "MARKER-reclaim", "MARKER-disconnect")
    disconnect = between(boot1, "MARKER-disconnect", "MARKER-kill")
    killed = between(boot1, "MARKER-kill")
    restart = between(boot2, "MARKER-after-restart")
    derived = re.findall(r"Economy prices derived: (\d+) of (\d+) items sell", boot1)
    tooltip = re.search(rf"ECON-TOOLTIP player={a} item=minecraft:sugar_cane count=64 lines=\"([^\"]*)\"", client_a)

    checks = [
        ("1. the economy opened on a fresh world", "Survival economy open" in boot1 and "Survival economy CLOSED" not in boot1),
        ("2. prices were derived for well over a thousand items from the server's recipes",
            bool(derived) and int(derived[-1][0]) > 1000),
        ("3. A's client shows the server's price in the tooltip",
            tooltip is not None and "Sells for 12.80 cr (0.20 cr each)" in tooltip.group(1)),
        ("4. /worth answers A from the server", "minecraft:sugar_cane: 0.20 cr each, 12.80 cr for 64 (hand)"
            in client_a),
        ("5. the sell chest opened", f"ECON-SCREEN player={a} title=\"Sell to the server\"" in client_a),
        ("6. closing it sold 64 sugar cane for 12.80 cr, once",
            re.search(rf"trade player={a} what=\"Sold 64 items for\" done=true cents=1280 ", sell_chest)
            is not None and sell_chest.count(f"trade player={a} what=\"Sold") == 1),
        ("7. A's balance is 12.80 cr and the sugar cane is gone",
            balances(sell_chest, a)[-1:] == ["12.80"] and none_found(sell_chest, a)),
        ("8. B is refused in Creative", f"trade player={b} refused=NOT_SURVIVAL" in refusals
            and "Trading is for Survival players." in client_b),
        ("9. B is refused for bedrock, which nothing in Survival makes",
            re.search(rf"trade player={b} .*refusal=NOTHING_SELLABLE", refusals) is not None),
        ("10. A listed 10 diamonds at A's own price",
            re.search(rf"trade player={a} what=\"Listed for\" done=true cents=50000 ", auction) is not None),
        ("11. B's client opened the auction house and the confirm screen",
            f"ECON-SCREEN player={b} title=\"Auction house 1/1\"" in client_b
            and f"ECON-SCREEN player={b} title=\"Buy for 500.00 cr?\"" in client_b),
        ("12. B bought them; the money moved between players and the server took none",
            re.search(rf"trade player={b} what=\"Bought for\" done=true cents=50000 ", auction) is not None
            and balances(auction, a)[-1:] == ["512.80"] and balances(auction, b)[-1:] == ["500.00"]),
        ("13. the diamonds moved from A to B exactly once",
            found(auction, b, 10) and none_found(auction, a)),
        ("14. A took back an unsold listing from /ah mine",
            re.search(rf"trade player={a} what=\"Taken back\" done=true", reclaim) is not None
            and found(reclaim, a, 5)),
        ("15. /sell all sold the wheat and emeralds before the kill",
            re.search(rf"trade player={a} what=\"Sold 69 items for\" done=true cents=27133 ", killed) is not None
            and balances(killed, a)[-1:] == ["784.13"] and none_found(killed, a)),
        ("16. the server was killed with kill -KILL", re.search(r"KILLED_PID=\d+", summary) is not None
            and "Stopping server" not in boot1),
        ("17. after the restart the economy opened from the journal",
            "Survival economy open" in boot2 and "Survival economy CLOSED" not in boot2),
        ("18. after the restart both balances are exactly what they were",
            balances(restart, a)[-1:] == ["784.13"] and balances(restart, b)[-1:] == ["500.60"]),
        ("19. nothing sold came back and nothing bought was lost",
            restart.count(f"No items were found on player {a}") >= 3 and found(restart, b, 10)),
        ("20a. B left with the sell chest open and the 3 sugar cane sold as the screen closed",
            f"{b} lost connection" in disconnect
            and f'trade player={b} what="Sold 3 items for" done=true cents=60 ' in disconnect),
        ("20b. after the restart B still has the bedrock the chest handed back, and no sugar cane",
            found(restart, b, 1) and f"No items were found on player {b}" in restart),
        ("20. no trade was left open", re.search(r"pending 0\b", restart) is not None),
        ("21. the book after the restart is the book just before the kill (same fingerprint)",
            bool(fingerprints(killed)) and fingerprints(killed)[-1:] == fingerprints(restart)[-1:]),
        ("22. the journal holds every record, each line checksummed",
            journal.startswith("voidcraft-economy 1") and all(
                re.fullmatch(r"[0-9a-f]{8}\t.*", line) for line in journal.splitlines()[1:] if line)),
    ]
    failed = 0
    for name, ok in checks:
        print(("PASS " if ok else "FAIL ") + name)
        failed += not ok
    print(f"{len(checks) - failed}/{len(checks)}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

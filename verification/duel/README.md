# The owner's fight: the USS Cosco against an Endeavour, both on ENGAGE ALL

`capture.sh` films a whole fight from a real development client with its integrated server. Every command in it
is one the owner can type:

1. `/voidcraftdev scenario sandbox ship cosco` builds the USS Cosco (and the sandbox's target drone).
2. `/voidcraftdev ship spawn endeavour <x> <y> <z>` builds an Endeavour 160 m north of her, bow on.
   - The Endeavour's search array sees 120° either side of her bow.
   - One built facing away never sees the ship she is to fight.
3. `/voidcraftdev engage <endeavour> on all` and `/voidcraftdev engage <cosco> on all` put both on ENGAGE ALL
   with WEAPONS FREE rules: every contact that is not friendly may be fought.
4. Each ship flies ORBIT round the other and fires every energy mount at every hostile it holds. Torpedoes are
   salvoed on a good lock (ADR-0087, ADR-0093).
5. The camera follows the Endeavour from behind and beside her, looking past her at the Cosco.
   - It takes a frame every ten seconds.
   - It sends `inspect combat`, `inspect shield`, `inspect condition` and `scenario status` every thirty.
   - It stops when the Endeavour's ship is gone, or after fifteen minutes.

It checks:

- **Setup:** both ships were built, and both were put on ENGAGE ALL.
- **For each ship**, from the server's own replies:
  - she flew ORBIT;
  - she targeted the other;
  - she fired energy volleys;
  - she pressed torpedo salvos.
- **Outcome:**
  - the Cosco's shields took hits (the owner's N1);
  - the Endeavour was destroyed, or at least damaged.
- **Evidence:** the fight was photographed and filmed.

```
verification/duel/capture.sh [out-dir]   # needs JDK 17, Xvfb, ffmpeg; 7 GB client heap
```

## Last run

Not run yet.

# Shield plasma visual upgrade

Reference: owner-supplied cinematic concept image, 2026-11-26. This is a visual target,
not a verified Minecraft screenshot; physically exact cinematic refraction is not guaranteed.

## Behavior

- Voidcraft menu > Graphics > Effects > Shield visuals: Plasma (new, default) or Legacy.
- Local preference persists in config/voidcraft-graphics.json and survives preset changes.
- Plasma: invisible untouched shield; hit reveals an irregular, expanding cyan energy patch.
- Area and intensity follow committed impact severity and animated ShieldBubbleSpec growth.
- GLSL 150 material animates flowing, domain-warped cloud/vein textures without rings.
- The existing soft flash, collapse, recovery, strain, colour selection and server simulation stay.
- On shader registration failure, original Legacy path is used automatically.
- No new particles or gameplay packets; same six-bubble and flare-source caps as before.
- Plasma has 18 cells per cube face (1,944 quads max) versus Legacy's original 10
  (600 quads), improving local curved edges; actual fill-rate cost must be benchmarked.

## Verification still required in a real Minecraft client

- Weak versus heavy hits: correct hit position, no permanent outline, no circular annulus.
- Hit with two or more weapons simultaneously; continuous fire must not strobe.
- Fast rotating VS2 ships and capital hulls (Endeavour, Bastion, Strake).
- Toggle Plasma/Legacy live and restart to check persistence.
- Custom shield colours, reduced motion (static filaments), reduced flashes, Iris/shader pack and resource reload.
- GPU frame timing before/after; the plasma fragment uses four texture samples.
- Confirm the final image visually against the supplied reference using screenshots/video.

Static/unit tests are not a substitute for in-game visual verification.

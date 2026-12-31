# Lumen, the ship computer

Lumen is the ship's computer: a conversational assistant that reads your ship and commands it through the same
consoles, controls and server checks a crew uses. It is designed in
[ADR-0136](decisions/0136-lumen-ship-computer.md) (the computer, its tools, the client),
[ADR-0137](decisions/0137-computer-control-yielding-claims-and-the-shipboard-link.md) (yielding console claims),
[ADR-0139](decisions/0139-lumen-wake-word.md) (the wake word) and [ADR-0141](decisions/0141-every-ship-its-own-computer.md)
(every ship her own computer).

Every ship has her own computer, with a seat of its own at her Computer Station. When her crew give it an order it
carries it out through the ship's own consoles, decided by the server exactly as a crew member's key press would be,
and what it starts keeps running after they walk away. A model only chooses which requests to make; the ship decides
every one.

## The blocks

| Block | What it does |
|---|---|
| `voidcraft:computer_core` | The ship computer. It runs while at least one core is intact and powered: 8 W, fed when a conduit, generator, reactor, storage or breaker touches one of its faces. A damaged core keeps working; a destroyed or unpowered one does not. With no working core Lumen is silent and every console still works by hand. |
| `voidcraft:computer_station` | A shared console with the `voidcraft:computer` role. It holds COMMAND and VIEWSCREEN, and is where the ship's own computer seat sits (ADR-0141): from it the computer takes the controls of any console nobody sits at. Right-click it to open the Computer Station screen. |

## The Computer Station

The screen has Lumen's conversation on the left and the ship's consoles on the right.

- **Consoles panel.** Each console role (Helm, Tactical, Operations, Engineering, Science, Damage Control) is shown as
  Free, Crewed, Automation, Yours, Captain or Other station, with a key:
  - **Take** claims a free console's controls for this station.
  - **Override** (pressed twice within four seconds) stands down ENGAGE ALL or a kept course holding the console, then
    takes it.
  - **Hand back** returns the controls.
- **Input line.** Type to Lumen, or type a tool's name for the typed console (below).
- **Settings, Clear, Cancel.**

You never need a model to use the station: the panel and the typed console do everything Lumen can.

## The ship's own computer (ADR-0141)

Every ship with a working computer and a Computer Station has one computer seat of her own at that station. It belongs
to the ship, not to whoever spoke to it:

- **You give the order, it is carried out.** Say "Lumen, follow that corvette, raise shields, and prepare the tractor
  beam" from anywhere aboard. The computer reads the sensors, selects the corvette as the Helm's target, orders the
  autopilot to follow it, raises shields and designates the corvette for the tractor beams. Each step is one audited
  command; it takes the consoles it needs as part of the order and does not ask whether it may.
- **It works through your console when you are at one.** Seated at Tactical, "raise shields" is your own key press.
  For the rest it uses its own seat.
- **A console somebody sits at is never taken.** The computer says who has it. A crew member who sits down at a
  console, or presses one of its keys, gets its controls back at once; per domain, so an Operations officer who sits
  down takes the beams back and leaves Tactical's guns with the computer.
- **An order outranks the ship's own automation.** If ENGAGE ALL or a kept course holds a console an order needs, the
  computer stands it down, as a crew member's key press there would, and says so.
- **The Captain's claim takes a console from the computer, never the other way round.**
- **What it starts keeps running.** A course, a beam or an engagement goes on after you stand up, leave the ship or
  log out, until a crew member takes that console, another order changes it, or her computer stops.
- **When the computer stops working, every console it took goes back that tick, and its seat closes.**
- **Nothing is claimed on a match ship.**

### Each ship, her own computer

The Endeavour's computer is not the Cosco's. Every ship's computer keeps its own conversation, its own chat log and its
own history, and the screen header names the ship. Walk from one ship to another and Lumen switches to the new ship's
computer the moment the server places you aboard her: an order still in flight aboard the first is cancelled, its
answers stay in the first ship's log, and nothing meant for her is carried out aboard the second (the server refuses
it, ``WRONG_COMPUTER``). Come back and the first ship's conversation is where you left it. Two ships with the same name
are still two computers.
## Talking to Lumen

- **G** opens Lumen from anywhere aboard, or over any console without closing it.
- **I** is push-to-talk, once you turn it on in Lumen's Voice settings. It was **B** until Issue #526, but a seated
  pilot's fire-group key has B too, and Minecraft gives one key to one binding. Minecraft saves every key, so a game
  that already ran with B keeps it until you rebind it under Controls.
- **"Lumen"** wakes it hands-free, once you turn on **Enable Wake Word** (see [The wake word](#the-wake-word)).
- Both keys can be rebound under *Voidcraft: Lumen ship computer*.

Lumen can do the same wherever you are aboard: it works through the ship's own computer seat, or through your console
when you sit at one that has the controls an order needs. A ship with a computer but no Computer Station (the Halcyon,
the hangar shuttle) acts only through the seat you sit in.

### How an order is carried out

- **One order at a time.** A line typed while Lumen is still carrying out an order is refused ("Lumen is still working
  on the last order"). Cancel stops it, and so do a new spoken order and boarding another ship. The next order is then
  taken at once and starts when the cancelled one has finished stopping. Nothing that order was still waiting for
  reaches the new one.
- **A spoken order belongs to the ship you spoke it aboard.** Lumen notes the ship when the microphone opens (the
  push-to-talk press, or the wake word). If you have left that ship before your words are transcribed, the order is
  dropped with "You left the Endeavour before the order was heard; say it again." The ship you are aboard now never
  carries it out.
- **Each step sees what the last one changed.** After an order that changes the ship, Lumen waits up to 1.5 s before
  its next step for the tool list the server sends after that order's answer. A console it has just taken is then
  usable in that step.
- **It never reports an action no tool performed.** Sometimes a model says something was done ("Shields are being
  raised", "has been designated as the navigation target") when no command was applied in that order. That answer is
  not shown. The model is told nothing was sent and asked once more to carry the order out or say why it cannot. If it
  makes the claim again, the answer is shown, but it starts with "No command was sent." A reading after a read tool
  ("All shields are raised") and small talk are never held back. The patterns are in `ActionClaims`.
- **Changing models keeps each ship's conversation working.** Each ship's conversation remembers which model it was
  last carried on with. When another model takes it up, it keeps the words and drops the tool calls, so one provider's
  call data (Gemini's thought signatures) is never sent to another.

### The transporter

Lumen works the ship's transporter through its first installation, as a crew member at its console would.
`transporter_status` reads the installation and the crew's communicators. `transporter_targets` lists what the console
offers as a destination, each with a token: her own ship and the ships her sensors hold (`ship 2`), the chosen ship's
landing sites (`marker 3`), stations and their sites (`station 1`, `site 2`) and beacons (`beacon 1`). Each comes with
why it cannot be chosen when it cannot. `transporter_choose` takes a token and presses the console key its row is, so
Lumen can choose only what the console offers and is refused where a click would be. `transporter_select_target`
still pairs two pads of her own; then `transporter_lock`, `transporter_energize` and `transporter_abort`, and
`transporter_recall_crew` by communicator number. No tool takes coordinates, and none starts an involuntary transport
(ADR-0152 Amendments 10 and 25).

Lumen gives the warp drive its orders as the crew do (Issue #43, [ADR-0171](decisions/0171-warp-drive-state-machine-transit-and-hazards.md)):
`warp_order` with `arm`, `engage`, `abort`, `resume` or `return`, the way she goes, `normal`, `transwarp` or `riptide`
(the warp panel's way keys), or `factor` with `factor` 1 to 9 (its factor keys, ADR-0185), is the Helm's `warp.helm`
command, and `warp_confirm`
is Engineering's `warp.engineering`. Both go through the station pipeline like a press on the warp panel, so a refusal
(no confirmed route, the field not full, Engineering not yet confirmed, going too fast) comes back in the drive's own
words. The route a warp flies is the one confirmed on the Helm's star map. `warp_emergency` is the emergency warp
override (ADR-0171 Amendment 5): the Captain's `warp.command` from the Captain's seat, otherwise the Helm's
`warp.helm`, which the drive accepts only when nobody is in the Captain's chair. `ship_system_status system=warp`
carries an `emergency` object (authorised, coils, working coils, whether it is physically possible and what stops it,
and what it overrides), so Lumen can say why an ordinary warp is held and whether an emergency warp would go.

### Tools

Every Lumen action is exactly one command a console key already sends (or a short sequence of them, in the order a
crew member presses them), submitted from the speaker's own console or the ship's computer seat. The station pipeline
decides it against the seat's role, lease and claims, and any consent the feature needs, exactly as for a key. A read
shows only what the matching console shows its own seat. Since 2026-11-28 every new console feature is checked for
Lumen in the same change (AGENTS.md, "Every new feature is checked for Lumen").

The systems added after the first catalog are reached through these tools:

| System | Read | Act |
|---|---|---|
| Warp drive (#43) | `ship_system_status system=warp` | `warp_order`, `warp_confirm`, `warp_emergency` |
| Star map and routes (#42) | `navigation_map` (focus, select, page) | `navigation_set_route` (destination key, fastest or safest, or clear) |
| Planet orbit (#41) | `ship_system_status system=planet` (the latest progress the crew was told) | `planet_orbit` (enter, leave, cancel; body, optional chart point) |
| Hull defense (ADR-0148) | `ship_system_status system=defense`, `systems_overview section=defense` | `defense_order` (polarize, level 1-4, stealth) |
| Repair drones (#803) | `ship_system_status system=drones` | `drone_order` (launch, recall, pause, resume, service one drone by number; recall_all; auto_on, auto_off) |
| Automation Console (ADR-0147) | `ship_system_status system=automation` | `automation_switch` (return fire, course keeper, custom rules) |
| Doors, airlocks, breakers | `ship_system_status system=fixtures` (numbered as the Automation Console's picker lists them) | `door_airlock_order`, `breaker_order` |
| Helm hover | `helm_status` | `helm_hover_mode` (full, fine) |
| Collision warning and last impact (#685) | `helm_status` (`lastImpact`, `warning`) | none: reading only; no automatic evasion |
| Shields | `shield_status` | `shield_reinforce`, `shield_window_policy` |
| Transporter power | `transporter_status` | `transporters_power` (Engineering), `transporter_standby` |
| Scanning in space (ADR-0184) | `survey_log` (her own survey log by bearing and distance, her charting reach and flare horizon; SENSORS seats) | none: the instruments have no console keys |
| Fire-control arrays (ADR-0192) | none: the tool refuses by name when none is fitted | `fire_control_mode` (passive, active, focused; optional array number): Tactical's `sensor.set_fire_control_mode`, one command per array. The structural scanner is Science's, through `sensor_mode` |

`navigation_set_route` asks the star map for the destination's routes from the ship's own charts and confirms the one
it offers, with the catalog revision and digest it was planned under, so the handler confirms that route or answers
that it changed. The ship's computer can now take the Transporter, Defense and Automation consoles as well as the six
bridge consoles (`ComputerConsoles.OFFERED`), and `claim_console` and `computer_take_control` name them.

Left out on purpose, because each stands for a person's own consent or the Captain's judgement: involuntary transport,
its authorization, releasing the brig, revoking a communicator and acknowledging a vacuum landing. Also not yet
reached: transporter scans and pattern locks, inhibitor modes, EWAR modes, per-consumer power priority, track lists,
barrages, answering one window request, and the drone tab's task assignment, fabrication and behaviour weights. Each
needs a numbering Lumen can be shown first.

The catalog is 75 tools, 31,849 characters (names, descriptions and parameter schemas, as `LumenCatalogBoundsTest`
counts them on 2026-12-31). The test keeps it within two thirds of the client's 48,000-character cut, 32,000, and within
the cut with every tool offered as unavailable. That leaves 151 characters: a new tool needs room made for it first,
by folding a key into its family's tool as a choice or by shortening text that is not needed to call a tool rightly,
never by raising the bound.

### The typed console

A line starting with `/`, and every line when no model is set up, is a tool command, run with no model:

```
help                              list every tool (unavailable ones in brackets)
help autopilot_order              describe one tool and its arguments
sensor_contacts                   a tool with no arguments
helm_set_throttle 40              a tool with one required argument
autopilot_order mode=follow standoff_m=80
announce_shipwide text="All hands, brace for impact"
autopilot_order {"mode":"hold"}   JSON works too
```

A unique prefix of a tool's name is enough.

## Settings (client-side, per player)

Settings are kept on your own machine in `config/voidcraft-lumen/<your-uuid>.json`, named after the Minecraft profile
the game was started with, and never sent to a server. A profile with no file of its own yet starts from a copy of the
newest earlier one, without its cloud consent, its standing instructions or its custom endpoint, and in the typed
console if it had chosen a cloud provider: those belong to the player who made them. Your conversation with each ship's
computer is kept in `voidcraft/lumen/history/<your-uuid>/<server>/<computer>.json`, one file per ship and words only.
`<server>` is a hash of the server's address and `<computer>` the number the server gives that ship's computer, so
neither names anything. A history kept per server before ADR-0141 (`<your-uuid>/<server>.json`) is not read: it cannot
be told apart by ship. Turning history off, in a world or at the title screen, deletes every one of those files for your
profile, on every server, and nothing is written again until it is turned back on; a launch with history off deletes
any that are left.

- **Answers from**: typed console only (the default), a local model, or a cloud model.
- **Cloud**:
  - Claude (Anthropic), Gemini, Mistral AI, OpenRouter, or your own OpenAI-compatible HTTPS endpoint.
  - **Model picker.** Each provider's page lists its known models in a dropdown (Claude: Opus 5.5, Sonnet 5.5, Haiku
    5.5, Fable 5.1; Mistral: Large, Medium, Small, Ministral 8B; Gemini: 2.5 Flash, Flash-Lite, Pro). **Other** takes
    any model id your key can use, and a model chosen before the picker existed is shown there.
  - **Claude** is spoken to through Anthropic's native Messages API (`POST /v1/messages`, `x-api-key`), not an
    OpenAI-compatible shim. The Claude 5 models always think, so Lumen asks for `low` effort, and a tool-using turn's
    thinking blocks go back with it unchanged (the API refuses the next request otherwise). `tool_choice` is never
    forced, because the newest models refuse it: when Lumen needs a tool call it says so in the system prompt.
  - **Mistral** uses its OpenAI-compatible chat endpoint (`https://api.mistral.ai/v1/chat/completions`).
  - Each provider has its own key (credential-store accounts `anthropic`, `mistral`, `gemini`, `openrouter`,
    `custom`) and its own consent.
  - Your API key is stored in the operating system's credential store (macOS Keychain, Linux Secret Service via
    `secret-tool`, Windows DPAPI), or for the session only when none is available. It is never written to the
    settings file.
  - **Consent.** A cloud model is used only after you agree, per provider, to what is sent:
    - *Sent:* your words, Lumen's answers, the tool list, and tool answers, which describe what your own station can
      see.
    - *Never sent:* your Minecraft account, the server's address, or any audio.
    - You can withdraw consent at any time.
  - **Rate limits.**
    - A free key runs out quickly: on 2026-10-24, Gemini's free tier allowed 20 requests a day for `gemini-2.5-flash`,
      and one order takes one request per step (a follow, shields and tractor order is about eight).
    - When the provider says to wait 30 s or less, Lumen waits and asks again, at most twice an order. It notes
      "The model is busy" in the chat.
    - A longer wait, such as a spent daily limit, ends the order at once with when the limit lifts.
- **Local**: runs Gemma 4 through `llama-server`, outside the game (see below).
- **Voice**:
  - Spoken replies, push-to-talk, the voice, speed (0.5x to 2.0x), volume, subtitles and a preview.
  - **Enable Wake Word** (off by default), with its own download and a live status line.
  - The activation **chime** and the spoken **acknowledgement** (both on by default; see
    [The chime and the acknowledgement](#the-chime-and-the-acknowledgement)).
  - The speech runtime's state, from its check before first use (see [The check before first use](#the-check-before-first-use)).
- **General**:
  - The computer's name, how it addresses you, its tone, your standing instructions, alerts aloud, and keeping history.

## Local inference

A local model runs in its own process (`llama-server` from llama.cpp b11840), never inside the game's JVM. Lumen's
settings show this machine's hardware and recommend a Gemma 4 model that fits.

Nothing is downloaded until you have seen every file, its source, size and licence, and pressed *Approve download*.
Every file is checked against its published SHA-256 before use. Files live under `voidcraft/lumen/` in your game
directory.

Each launch of `llama-server` requires its own random key, passed in its environment, so no other program on your
machine can use your model. The local model's threads are capped to leave cores for the game. *Think first* is off by default because it is several
times slower on a CPU.

### GPUs

- **What is scanned.** The first time the settings show local inference, Lumen lists every graphics adapter. It runs
  the system's own tools as helper processes, each stopped after 20 s, and never inside the game:
  - On Windows, PowerShell, given a fixed script on standard input, reads each display adapter and the driver's own
    64-bit memory figure. WMI's figure stops at 4 GiB.
  - `nvidia-smi` reports NVIDIA memory, free memory and the driver.
  - `vulkaninfo --summary` reports which GPUs Vulkan exposes, and whether each is discrete or integrated.
  - Linux keeps its `/sys/class/drm` reading.

  The tools are looked for when the first scan runs, not when the game starts. The result is kept until you
  rescan. A start waits for a scan that is still running, for at most 90 s, longer than its worst case of 78 s.
- **What is recommended.**
  - The model goes on a discrete GPU Vulkan exposes, whichever adapter draws the game.
    - Every layer goes there when its need fits in the GPU's free memory with llama.cpp's 1 GiB margin to spare;
      otherwise part of them do.
    - Free memory is read only from `nvidia-smi`. For other GPUs the plan uses total memory, and says so.
    - Measured with b11840's Vulkan build: E2B needs 1,605 MiB and E4B 3,150 MiB. 12B's 7.4 GiB is an estimate.
  - An AMD integrated GPU is used when no discrete GPU can take the model.
    - On a Radeon 780M it read a 2,152-token prompt 4.4 to 4.7 times as fast as the processor build, in two runs each.
    - It wrote 1.45 to 1.6 times as fast.
  - Intel's integrated graphics were not measured, so the processor build is planned for them. Intel's discrete Arc
    GPUs are used like any other discrete GPU.
  - macOS on Apple silicon uses Metal. Lumen's catalog has only a processor build for macOS on Intel, and for Windows
    and Linux on ARM.
  - When local inference is not advised, the GPU stays in the advice: a model you try anyway still runs on it.
  - Each adapter is listed with why it is or is not used.
- **The override.** The Voidcraft menu's Local AI page keeps three settings. Your settings file stores them as
  `localBackend`, `localDevice` and `localGpuLayers`; a file written before them reads as Automatic.
  - *Backend*: Automatic, CPU, Vulkan or Metal.
  - *Device*: a GPU by its driver's name.
    - Two identical cards are told apart by `llama-server`'s id, such as `Vulkan1`, once a start has listed them.
    - A name you choose must match exactly: a missing "RTX 3080 Ti" is never taken to be a present "RTX 3080".
    - Metal has one GPU, so no device is chosen on a Mac.
  - *GPU layers*: Automatic, or a number for `-ngl`. Automatic lets llama.cpp fit the layers to free memory when it
    starts; a number you set is not reported as a shortfall.
  - Automatic on a machine the advice keeps on the processor says so if you set a device or a layer count.
  - A choice whose build is not downloaded is refused, with the plan that fetches it (`runtime-vulkan`,
    `runtime-cpu`). Another build is never run in its place.
  - The multimodal projector is not loaded or downloaded. Lumen sends the model text only, and the projector took
    738 MiB of GPU memory.
- **What really happened.** `llama-server` runs with `-lv 4`, and its startup log is kept apart from the rolling
  log.
  - The status reads from it the device the model went to, how many layers are on the GPU, and the GPU memory they
    hold, beside the model and backend. If a GPU was asked for and the model is not wholly on it, the status says
    why.
  - After a crash, nothing is reported until the restarted server's own log is in.
  - Stop takes effect at once, even while a start still waits for the scan, the device list, or a download or
    benchmark ahead of it: nothing is launched after it.
  - Pressing Start again with the same settings while a start is pending or loading joins that start, so the model
    is loaded once.
  - The thread count is given to `llama-server` when it starts. A count above the machine's processors less two is
    lowered to that, and the status says so.
  - Before loading the weights, a start checks their SHA-256 (hashing only when their `.verified` record does not
    match), and refuses damaged weights. The settings never hash a file while they draw:
    - a file of the right size with no record is hashed on a thread of its own;
    - if it fails, it is planned again as missing, so it can be approved and replaced.
  - A `llama-server` left running by a game that ended without stopping it (a crash, a killed launcher) holds GPU
    memory and a port.
    - Each launch records its process id, start time and program in `voidcraft/lumen/bin/llama/llama-server.pid`.
    - The next start ends that process, but only if it is still that program in Lumen's own folder, started at that
      time.
- **Not changed.** `llama-server` b11840 keeps a prompt cache of up to 8,192 MiB of main memory by default
  (`--cache-ram`). Lumen leaves it at that, and its memory advice does not count it.

## Voice

Speech recognition (Moonshine through sherpa-onnx) and speech synthesis (Kokoro through sherpa-onnx) run on your
machine, outside the game. Only the transcript of what you said goes to your model; no audio leaves your machine.

### Installing the speech runtime on Windows

sherpa-onnx comes as two Python wheels: one with the programs and one with the libraries they load, `onnxruntime.dll`
1.28 among them. A wheel is a zip, so Lumen unpacks it without Python. But unpacking a wheel is not installing it:
pip puts both wheels' libraries in the same folder as the programs, and a plain unzip leaves them apart.

On Windows that broke every voice feature (Issue #526):

- Windows looks for a DLL in the program's own folder, then in `System32`, and only then on `PATH`.
- Windows ML keeps an `onnxruntime.dll` 1.17 in `System32`.
- So every sherpa-onnx program loaded 1.17, asked it for API version 28, was refused ("The requested API version
  [28] is not available, only API versions [1, 17] are supported in this build"), and crashed.

Lumen now does what pip does (`SherpaInstall`):

- It copies the core wheel's three DLLs beside the programs, in `sherpa_onnx_bin-2.0.0.data/data/Scripts`.
- It copies each one only if its bytes match the SHA-256 the wheel's own `RECORD` gives, and only if the wheel's
  second copy, under `sherpa_onnx/lib`, is identical.
- It copies under a temporary name of its own, checks the copy, and then moves it into place.
- It works on one build at a time. A speech download unpacks and prepares the build while holding that build's lock,
  and the check below holds it from preparing the runtime to the end of the version program. So two preparations never
  share a half-written copy, and the check never runs a program the download is still unpacking.

**An install made before the fix is repaired in place**, the next time voice is used: the libraries are already on
disk, so nothing is downloaded. A library that does not match its record is refused, and the voice check names the
file. Linux and macOS are unchanged: their loaders read `LD_LIBRARY_PATH` and `DYLD_LIBRARY_PATH` before their system
directories.

### The check before first use

A downloaded model is not a working voice. So once a session, off the game's thread, before the first program runs,
Lumen checks the runtime. It is started by the first use: the wake word turning on, push-to-talk, a spoken reply or
a preview.

1. It prepares the runtime: on Windows, the libraries beside the programs, as above.
2. It runs `sherpa-onnx-version` (about 30 ms) and checks the ONNX Runtime the program reports. That program does not
   crash on the wrong library; it prints `onnxruntime version : 1.17.1` and exits normally. So the version is the
   evidence, not the exit code.
3. When Kokoro is installed, it synthesizes one short line with your voice settings and requires it to be audible.
   The line is the acknowledgement ("Yes?"), which is kept for the wake word.

Its outcome is shown on the Voice page:

| State | Meaning |
|---|---|
| Not checked yet (`UNCHECKED`) | Nothing has used voice this session. |
| Checking (`CHECKING`) | The check is running. The wake word does not open the microphone, and push-to-talk and speech wait for it. |
| Ready (`READY`) | The programs start, with the versions they reported (sherpa-onnx 2.0.0, ONNX Runtime 1.28.2), and Kokoro spoke. |
| Missing (`MISSING`) | The runtime or a model is not downloaded. It is checked again, at most every 10 s, once files appear. |
| Failed (`FAILED`) | It is here but does not work. The headline and detail say why. |

After a failure, every use fails with the same cause, and nothing is run against a broken runtime. It is checked
again when you press Preview, when you turn the wake word off and on, or when the Voice page asks for it
(`Voice.checkHealth(true)`), as it should after a speech download. Asked for again while a check is running, it runs
once more after that check ends, rather than taking the answer of one that may have started before the download did.

### The chime and the acknowledgement

- **The chime.** When the wake word is heard, a short rising two-note computer chime plays at once, at your voice
  volume. Push-to-talk plays it as the microphone opens. It is made in code, so there is no sound file and no licence.
- **The acknowledgement.** When you say "Lumen" alone and then wait, Lumen answers "Yes?", or "Yes, Captain?" with
  the persona's form of address, before you give the order. It is synthesized ahead of time for your voice, speed and
  form of address, so it plays once the settings have stood still for a second: dragging the speed slider makes it
  once, for the speed you stop at, and a version still being made for an earlier setting is stopped. It is not said:
  - when you have already started the order ("Lumen … raise shields");
  - when it is not ready yet.
- **Both are on by default**, and each has a setting.
- **Neither can wake Lumen or become an order, and neither clips your order.**
  - While the chime sounds, the wake word hears only the voice band, below about 1 kHz. The chime's two notes are
    above it, so its echo starts nothing. If you start the order during the chime, it is heard from your first word.
  - The acknowledgement is speech, so nothing is heard while it plays, nor for a quarter of a second after. An order
    you start over it and are still saying when it ends has lost its start. It is not carried out: Lumen says in its
    chat "Lumen didn't catch the start of that over its own voice. Say it again." and waits another six seconds.
  - The same holds for anything you start saying over one of Lumen's replies while it waits for your order.
  - So the quickest way is to keep talking straight after the chime, or to wait for the "Yes?".

### When voice goes wrong

Every voice failure is one short line in Lumen's chat, with the whole technical detail (the program's own error
output, the versions, what to do) folded under it, and the same in the game's log (`voidcraft/lumen/voice`). The same
failure is reported once, not every time it recurs. Some of the lines:

- "Voice recognition is unavailable: Windows loaded an incompatible onnxruntime.dll."
- "Spoken replies are unavailable: the speech runtime crashed."
- "The speech runtime is unavailable: a library the speech runtime needs is missing."
- "The speech runtime is unavailable: the game folder's path is too long for Windows."
  - Windows cannot start a program from a path over 259 characters.
- "The microphone is unavailable: no microphone could be opened."
- "Sound output is unavailable: no speaker could be opened."
- **"The microphone gives only silence: check Windows' input device, its level and noise suppression."**
  - That is the Windows line. On macOS it points to System Settings > Sound and the microphone permission, and on Linux
    to your sound settings' input device (pavucontrol, alsamixer). The wake word's status line names the same place.
  - This means push-to-talk was held for 1.5 s or more, and every sample the microphone delivered was within 8 of
    zero, out of 32,768.
  - A voice near a working microphone peaks in the thousands, and a quiet room's own noise in the tens. So this is a
    muted microphone, the wrong input device, or a driver whose noise suppression removes everything.
  - A shorter press is only "Push-to-talk heard nothing.", so changing your mind is not reported as a broken
    microphone.
  - The wake word does not say this in the chat, because a quiet room through noise suppression is also silent. After
    a minute of it, its status line says the microphone has heard only silence.

A preview reports **Played** only once its sound has reached the speaker. Otherwise it reports what went wrong, in the
same words.

### How fast it is

Measured on 2026-10-24 on an HP Victus 16 (Ryzen 7 8845HS, Windows 11) with the live check below. The ranges are with
the machine idle; with other builds running, each step took up to about half as long again.

| Step | Time |
|---|---|
| Keyword spotter, one run (almost all of it loading the model) | 0.96–1.04 s |
| Moonshine, one utterance | 1.12–1.30 s |
| Kokoro, to the first sentence's audio | 2.6–3.0 s; later sentences are made while earlier ones play |
| The chime, after "Lumen" ends | 1.2–1.5 s |
| The acknowledgement, after "Lumen." ends | about 2.7 s |
| An order taken, after its last word | 1.8–2.4 s |
| The preview, to its first sentence | about 3.6 s, longer on the first press of a session, which includes the check |

Since Issue #526 a short utterance is checked for the wake word after 300 ms of quiet instead of 700 ms
([ADR-0139](decisions/0139-lumen-wake-word.md) Amendment 1), which brings the chime about 400 ms sooner. The spotter
was measured on one thread and on two, and two were no faster, so it keeps one.

### Testing voice without a microphone

Two developer-only seams, both off unless set, let a harness drive the whole pipeline in a real client. Each logs a
warning when it is on.

- `-Dvoidcraft.lumen.dev.micWav=<file.wav>` replaces every microphone Lumen opens, push-to-talk's and the wake word's,
  with that file.
  - Each time a capture opens, the file plays from its start at real-time pace, then silence until it closes.
  - It goes through `MicrophoneCapture`'s own line seam, resampled to the rate the capture asks for, so the detector,
    spotter and recognizer get it exactly as they would get a microphone.
  - The wake word opens its capture only after the runtime check passes, so the file starts then.
- `-Dvoidcraft.lumen.dev.speakerTee=<directory>` writes every clip Lumen plays to that directory as well as playing it:
  the chime, the acknowledgement, each sentence of a reply, the preview.
  - The clips are WAVs at the volume they were played at, numbered in the order they started:
    `lumen-0001-chime.wav`, `lumen-0002-acknowledgement.wav`, `lumen-0003-speech-1-0.wav`.
  - A later session numbers on from the highest number already there.

**The live check.** `LumenVoiceLiveCheck` runs the real programs, models, speaker and default microphone. It is
tagged `live`, so `build` never runs it.

```
LUMEN_VOICE_GAME_DIR=<a copied game directory> ./gradlew lumenLiveEval --tests "*LumenVoiceLiveCheck"
```

It writes inside that directory (it repairs the runtime there, as the game would), so point it at a copy, never at a
player's own instance. `LUMEN_VOICE_OUT` chooses where its clips go. It:

1. repairs and re-checks the install;
2. runs `sherpa-onnx-version`;
3. times Kokoro, the keyword spotter (one thread and two) and Moonshine on "Lumen, raise shields.";
4. plays the chime and a sentence on the default output at half volume;
5. records the default microphone for a few seconds while the speaker plays. The recording is analysed in memory and
   kept nowhere;
6. drives the wake word through `LocalVoice` on the WAV-microphone seam: "Lumen, raise shields.", then "Lumen … raise
   shields" with a short pause, then "Lumen." and a wait for the acknowledgement;
7. presses Preview;
8. runs the utterance gate before and after the early check.

## The wake word

With **Enable Wake Word** on (Lumen's settings, Voice), you need not hold push-to-talk. Aboard your ship, say
**"Lumen"**:

- **"Lumen, raise shields."** The chime plays as the name is heard. The words after the name are the order, as if you
  had said them with push-to-talk.
- **"Lumen."** On its own: the chime, then "Yes?" (see [The chime and the acknowledgement](#the-chime-and-the-acknowledgement)).
  Whatever you say in the next six seconds after it is the order. You need not wait for the prompt: "Lumen … raise
  shields", with a pause, works too.
- **"OK, Lumen, …"** or **"Hey Lumen, …"** works too. The name must come first, after at most two such words.

When it listens:

- Only while you are aboard a ship whose computer is operational. Anywhere else the microphone is closed.
- Not while you hold push-to-talk, which works exactly as before and has the microphone while it is held.
- Never while Lumen is speaking, nor for a moment after, so its own replies, announcements and alerts cannot wake it.
  You cannot interrupt Lumen by voice; push-to-talk still cuts it off.
- The order goes to the ship you were aboard when it heard "Lumen". If you have left her by the time the order is
  transcribed, it is dropped with a note; see [How an order is carried out](#how-an-order-is-carried-out).

Everything happens on your machine. A small keyword model listens for the name (sherpa-onnx's keyword spotter, run as
its own program outside the game, like Moonshine and Kokoro). When it hears something like "Lumen", Moonshine
transcribes the sentence. The sentence is used only if it really starts with "Lumen". No audio is sent anywhere. The only audio written is a temporary clip each check reads, which is deleted straight
after (beside it stays a one-line file naming the keyword).

**The download.** The wake word needs the keyword model, about 6 MB: four files from the model author's ModelScope
repository, each checked against its published SHA-256. It also needs the speech runtime and Moonshine, if you do not
have them yet. Turning the setting on shows the files on the Voice tab, and nothing is fetched until you press
*Approve download*.

**When it goes wrong:**

- **A microphone that will not open, or is unplugged.** Lumen says so once in its chat and tries again every 30
  seconds; push-to-talk and typing keep working.
- **Something that only sounded like "Lumen".** "Luminous" is the usual culprit. It is ignored, and counted on the
  status line. Three in a minute rest the wake word for 30 seconds, with a note in the chat.
- **The spotter failing three times in a row.** The microphone is closed until the next retry.
- **Turning it off.** The microphone closes within a tick, and anything heard but not yet acted on is dropped.

**What it costs.** Nothing in silence. Each sentence it checks costs about a second of one processor core, at most
one at a time and at least 1.5 seconds apart. A sentence whose start was checked at a pause and turned out not to be
the name ("Okay … Lumen, set course") is checked once more, whole, when it ends, even if that is sooner than 1.5
seconds after the first check.

The wake word is always "Lumen", even if you rename the computer.

## Alerts

With *Alerts aloud* on, Lumen raises the ship alert your HUD already shows when its severity rises: at most one every
six seconds, never the same alert within a minute, and only while the ship's computer works.

## Multiplayer

- Every answer goes only to the player who asked. Lumen's tools answer only from what the ship computer's own seat is
  sent, as any console is: its own sensor picture, and the readouts of the consoles whose controls it holds.
- Any crew member aboard can give a ship's computer orders; each player's own model (or typed console) decides which
  requests to make, and the ship decides every one. Two players on two ships talk to two computers.
- Shipwide announcements (`announce_shipwide`) need a station holding COMMAND (Captain, Conn, Computer Station). They
  go to everyone aboard, and each player's own client speaks them.

## Server operators

- `config/voidcraft-lumen.properties`:
  - `enabled=false` switches the ship computer off;
  - `link=false` lets the computer answer only a crew member at a Computer Station or a console, rather than anywhere
    aboard.
- The same switches as system properties: `-Dvoidcraft.lumen=off` and `-Dvoidcraft.lumen.link=off`.
- With the computer off, every console works as before.
- Lumen sends no request to any model from the server. Inference happens on each player's own machine, or at the cloud
  provider they chose.

## Fitting a ship with a computer, and retrofitting one

Lumen works on a ship only while that ship's computer is `OPERATIONAL`: at least one intact
`voidcraft:computer_core` served watts by her power network ([ADR-0136](decisions/0136-lumen-ship-computer.md)
D2). The Computer Station (`voidcraft:computer_station`, D3) is the computer's own console. Placed blocks are the
whole of it, so a ship gets a computer the way she gets any other fitting.

### What the built-in ships carry

Every built-in hull a player crews was fitted by the Lumen computer fit-out. Each core is fed by the ship's own
network, the same way her other powered fittings are. Coordinates are ship-local, relative to the hull's plate
centre (`+z` the bow, `+x` port).

| Ship | Computer core | Computer Station | Proven in process by |
|---|---|---|---|
| *Endeavour* (`EndeavourHull`) | one, standing on engineering's deck against the port wall at (6, 2, −4): the `z = −4` branch conduit runs under it and up the wall beside it | one, on the bridge's port wall at (5, 2, 12), between the instrument viewport and Engineering | `SandboxScenarioIntegrationTest` |
| *USS Strake* (`StrakeHull`) | one, in engineering's aft row at (1, 2, −36), beside the middle storage block, on the plant's own deck conduit aft of the series breaker | one, on the bridge's port wall at (4, 2, 29), between the viewport and Engineering | `StrakeReadinessIntegrationTest`; `StrakeHullTest` holds it on the plant's network and the breaker still in series |
| *USS Cosco* and *USS Tempest* (`CoscoHull`, both profiles) | two, on the floor of the saucer's Computer Core room (Cosco deck 7, Tempest deck 5), six cells apart and clear of its columns: one on bus A, one on bus B, so either bus keeps the computer running alone | one on each bridge, opposite Damage Control | `SandboxCoscoIntegrationTest` and `SpawnTempestCapitalTest` (`./gradlew capitalScenarioTest`); `CoscoSystemsReservationTest`, `CapitalHullCountsTest` and `CoscoOutputPinTest` on every build |
| *Halcyon* (`HalcyonHull`) | one, in engineering's deck at (1, 0, −8), beside the spine | none: her one seat is the Conn, whose role holds every domain, so her pilot talks to Lumen from it ([`halcyon.md`](halcyon.md)) | `SoloScenarioIntegrationTest`; `HalcyonHullTest` holds it on the reactors' network |
| Hangar shuttle (`ShuttleHull`) | one, in the belly at (−1, 0, −1), on the spine and the midships conduit | none: her one console is the Helm | `HangarServiceTest`, after a launch |
| *Tender* (`TenderHull`) | one, in the pod bay's deck at (−13, 0, −1), on the hatch's feed from the pod bay's reactor | none: she has no bridge, and her crew work consoles at her bays | `HangarServiceTest` |

The Halcyon's, the shuttle's and the Tender's cores each took a cell of deck or belly, one block for one, so those
hulls' block counts, masses and seals are what they were (and the shuttle's docked shell is unchanged). The
Endeavour, the Strake and the two capital hulls each gained the blocks their cores and stations stand in; their
pinned counts were re-taken with the reason (`StrakeHullTest`, `StrakeCombatComparisonTest`,
`CapitalHullCountsTest`, `CoscoOutputPinTest`, [`uss-strake.md`](uss-strake.md), [`uss-cosco.md`](uss-cosco.md),
[`uss-tempest.md`](uss-tempest.md)).

**Hulls left without a computer, on purpose.** The sandbox's target drone and the escape pod nobody crews carry
neither block (`SandboxScenarioIntegrationTest` and `HangarServiceTest` assert `NO_CORE`). Nor do the scripted
enemy hulls (`ScenarioHulls`' warship, raider, bastion, gunboats, corvettes and torpedo boats) or the measuring hull
(`ScaleProbeHull`). No player boards them in any scenario, and their crews are scripted server seats. A core there
would be an 8 W load and a damage target with no crew to give its computer orders. The data-driven survey skiff (`data/voidcraft/space/vessels/survey_skiff.json`) is not fitted either: changing a
vessel template changes what ADR-0111's vessel ledger is built from, and that is a separate change.

A Cosco built at a test length too short for her Computer Core room (the 200- and 230-long hulls the pins use)
carries no core, and her plan names it among its omissions: "she has no Computer Core room to hold the ship
computer's cores".

### Ships already in a saved world

A ship built before the fit-out keeps loading and working exactly as she did. She has no core, so her computer
answers `NO_CORE` and Lumen tells her crew there is no computer core. Every console still works by hand. Nothing
needs a migration. What was checked:

- **Component files.** A ship's component records are written by the generic `ComponentCodec` by type id, at the
  same schema version (3). An old ship's file names no computer type, and a core's record is that same generic
  record, re-derived from the block after a restart (D2). Nothing new is persisted for the computer.
- **Availability is never stored.** `ShipComputers` answers from the component index and the last power
  allocation each time it is asked, so an old ship cannot hold a stale "computer present" state. Nothing else in the
  ship simulation depends on it (D14). The one feature gated on it, the Computer Station's yielding console claims
  ([ADR-0137](decisions/0137-computer-control-yielding-claims-and-the-shipboard-link.md)), needs a Computer Station,
  which an old ship does not have.
- **Consoles bind themselves.** No station binding is saved: every console block binds its own station when it
  loads, so a Computer Station placed on an old ship binds like any other console.
- **No record keeps a template's shape.** No scenario, spawn or match record stores a built-in hull's block count
  or digest (the match ledger keeps engine ids, ship keys and forced chunks). The pins above are tripwires on the
  generators, not world data. A ship spawned before keeps her old blocks, and the next spawn gets the computer.
- **Hangars.** A docked craft is rebuilt from the current blueprint at every launch, and the shuttle's core
  replaced a belly cell, so the shell a carrier keeps is the same. Hangar bays are registered by the running
  scenario and are not saved.
- **The capital palette.** `CoscoBlocks.Block` gained two entries. Its byte codes live only in the generator's
  in-memory section buffers, so no saved byte names them.
- **Block ids.** `voidcraft:computer_core` and `voidcraft:computer_station` are new registry entries. No existing
  block or item id changed.
- **Going back.** A world saved with a core, opened by a build from before ADR-0136, refuses that ship's component
  file as an unknown component type. That is the codec's rule for every new component type, not something
  particular to this one.

### Fitting a computer by hand

1. **Get the blocks.** Both are in the creative inventory's Voidcraft tab (which lists every Voidcraft item) and its
   Functional Blocks tab, or `/give @s voidcraft:computer_core` and `/give @s voidcraft:computer_station`. No Voidcraft
   functional block has a crafting recipe or a loot table: the only recipes the mod ships are the four space-suit
   pieces in `data/voidcraft/recipes`. So, like a reactor core, a conduit or any console, neither block can be
   crafted or mined in survival yet, and the fit-out did not invent a recipe pattern for two blocks. A survival
   path for Voidcraft's fittings is a decision for its own issue.
2. **Place a core** where one of its six faces touches a node of the ship's power network: a conduit, a reactor
   core or generator, a storage block or a breaker. A core that touches none is `UNPOWERED`. It draws 8 W at
   `NORMAL` priority, so it sheds with the sensor arrays and hull cameras, and Engineering can raise it like any
   load (`power.set_priority`). Place two on different networks for redundancy: any one served core is enough.
3. **Place a Computer Station** on the bridge, or anywhere aboard the crew can reach. It needs no power; the
   computer's availability is its core's.
4. **Check it.** `/voidcraftdev inspect component <ship> voidcraft:computer/core` lists each core with its cell
   and health. Lumen's `computer_status` read tool, which the station's typed console also runs by name (D13),
   reports the cores and whether they are served.

On a moving hull an operator can place the blocks in the ship's own shipyard region with `/setblock`, as
`scripts/block-built-flight-smoke.sh` places thrusters. There is no `/voidcraftdev` command that fits a computer.
Placing the two blocks is the whole retrofit, and the dev-command suite (`bootstrap/devcommand`) was outside the
fit-out's scope.

## Real-client checks

Three harnesses drive a real development client (Issue #526). None is part of `build`. Each is a `.java.txt` that is
copied into the client for one run and taken out again afterwards. Run them with no other Gradle work going on.

- **`python verification/lumen-live/run.py`** (`LumenTour`): every ship her own computer, end to end. It spawns the
  Endeavour and the USS Strake in `voidcraft:space` and orders each by the typed console, so no model is needed. Then
  it reads back what the server did, from its own `inspect` output. The steps:
  - an order from the bridge floor raises her shields and holds station, the computer taking Tactical and the Helm;
  - the Computer Station opens;
  - her autopilot still holds ten seconds after the player leaves;
  - the Strake's computer is a different one, with its own empty conversation;
  - back aboard the Endeavour, her conversation is where it was left;
  - a helmsman who sits at the Helm takes it back;
  - with her core destroyed, the computer does nothing.

  It goes through `scripts/client_evidence.py`. On Windows it uses the host display; on Linux, Xvfb. It ends on
  `LUMENTOUR DONE` or `LUMENTOUR FAILED`, and the screenshots and `client.log` are saved under
  `build/reports/lumen-live/`.
- **`python verification/lumen-live/run.py --ai`** (`LumenAiTour`): the same bridge with a real model, the player's
  local Gemma 4 E4B on the backend the hardware scan recommends. It downloads the `llama-server` build that choice
  needs if it is missing (the approved plan, SHA-256 checked) and starts the model. Then it gives orders in plain
  words: "Raise the shields and hold station here.", "How are our shields?", "Follow the drone." Each is judged by
  what the server did and by whether the answer asked for permission. The model must already be in the game
  directory's `voidcraft/lumen` folder.
  - **Result (2026-10-25), on this laptop:** 10/10, with E4B fully on the RTX 4070 (43/43 layers on Vulkan0) and the
    shields started down. Both orders were carried out (the server held the shields up and the station), the shields
    were reported as they stood, and the drone was followed in one call (`autopilot_order` with its `contact_token`).
  - **Earlier runs** of the same model found the two failures the agent now guards against.
    - It answered with no tool call ("Shields are being raised.") or after reading only ("I am now ordering the ship
      to follow it.").
    - The guard (`ActionClaims`) catches such an answer and never shows it as done. The round asked again must call a
      tool (`tool_choice: required`), and an answer that still claims it is marked "No command was sent."
- **`python scripts/lumen-ui-smoke.py [--phases menu,checks,world] [--sizes 1920x1080@4,1280x720@2] [--sections ...]`**
  (`verification/lumen-ui/LumenUiWitness.java.txt`): the Voidcraft key on the title screen and the pause menu, every
  menu page at each size (scrolled through, every frame audited with the client's own font for text that is cut off
  or overlapping), and, in a world, the Computer Station, the consoles panel, the G overlay and the pause menu. The
  `checks` phase (run only when named) judges in the client what a frame cannot show: Keep history turned off at the
  title screen deletes the profile's conversations, the API key field narrates only its length and gives nothing to
  copy, typed text survives a resize, and a slider saves once, when it is let go of, not while it is dragged. It
  runs in a game directory of its own under `--out`, never the repository's `run/`. Build first with
  `./gradlew classes clientClasses jar`: the launch runs the subprojects' jars from `build/subprojects/*/libs`.
  `report.txt` holds PASS or FAIL per check, and the frames that were reviewed are kept in `verification/lumen-ui/frames/`.

## What was verified, and how

- **In process, on every build** (`./gradlew build`):
  - The computer's availability, the claims and each ship's own computer seat: `ComputerConsoleClaimsTest`,
    `ShipComputerSeatsTest` and `LumenServiceTest`.
  - The tool protocol and its codec: `LumenCodecTest`.
  - The agent loop against a fake model and fake tools: `LumenAgentTest`, including the catalog awaited after an
    action and the answers held back for claiming what no tool did (`ActionClaimsTest` holds the patterns).
  - The controller's turns, ships and spoken orders against a fake model behind the HTTP seam:
    `LumenControllerTest`.
  - The providers against canned HTTP answers, the typed console, settings, history, the runtime supervisor and
    downloads, the credential stores against fake processes, and voice against fake audio.
  - The wake word ([ADR-0139](decisions/0139-lumen-wake-word.md)): `WakeWordTest`, `UtteranceDetectorTest`,
    `SherpaKeywordSpotterTest` and `WakeWordListenerTest`. Its Amendment 1 is covered there too: the cues, the early
    check and its second look, the window judged by the speech's start, the order begun while the name was checked.
  - The voice on Windows (Issue #526):
    - `SherpaInstallTest`: an old install repaired in place, a damaged library refused, Linux left alone.
    - `SherpaRuntimeCheckTest`: `System32`'s 1.17 refused by its version.
    - `VoiceProblemTest`: each failure's words.
    - `LocalVoiceTest`: the check, a failed runtime failing every use with its cause, reported once; a preview
      reported only after its sound reached the speaker; the silent microphone and no false alarm for a quiet room.
    - `ChimeTest`, `DevAudioTest`, and `VoidcraftKeyDefaultsTest` (no two default keys alike).
- **By hand, against the real programs** (ADR-0139 D5): the real keyword spotter and Moonshine on 36 utterances in
  four Kokoro voices, clean and with noise added, to choose the keyword's boost and threshold. 21 of 24 wake words
  were heard, and every false wake was "luminous", which the transcript check refuses.
  - The built-in hulls' fit-out (see above).
- **Live against a real model** (not part of `build`):
  - `./gradlew lumenLiveEval` runs the real server tool catalog, behind the real `LumenService` gate, against a
    simulated ship, and checks four orders by what changed on the ship rather than by what the model said.
  - It needs `LUMEN_EVAL_KEY_FILE` (a file holding a Gemini API key). `LUMEN_EVAL_MODELS` (comma-separated) chooses
    the models and `LUMEN_EVAL_LOCAL` adds a running `llama-server`.
  - `LUMEN_EVAL_PAUSE_S` pauses between orders, to stay under a free key's per-minute limit.

  - `LUMEN_EVAL_LOCAL_THINKING=1` lets the local model think first.
  - An order whose good outcome is "nothing changed" passes only if the model asked the ship about its consoles,
    so a model that does nothing cannot pass it.

  The runs on 2026-10-24. The prompt had been told to take FREE consoles without asking, to read the shields through
  `systems_overview` and never to write a tool's name instead of calling it. Gemini was run with
  `LUMEN_EVAL_PAUSE_S=20`; Gemma 4 E2B (Q4_0) ran on `llama-server` b11840 on this container's 4 vCPUs, with no GPU,
  `-c 8192 -t 3`:

  | Model | Follow, shields, tractor | Crewed Engineering | ENGAGE ALL holds the Helm | Shields, read only |
  |---|---|---|---|---|
  | `gemini-3.5-flash` | PASS, 9 calls | PASS | PASS | PASS |
  | `gemini-2.5-flash` | stopped by its daily limit after 7 of 8 steps, every one correct | daily limit | daily limit | PASS |
  | Gemma 4 E2B, local, thinking on | FAIL: read the consoles, then said what it would do | PASS, 21 s | FAIL: no console read | PASS, 9 s |
  | Gemma 4 E2B, local, thinking off | FAIL: asked for a designation | FAIL: no tool called | FAIL: no tool called | PASS, 3 s |

  - **Before the prompt change**, `gemini-2.5-flash` asked permission to take the consoles instead of taking them, and
    said it could not see the shields.
  - **What it means for local play.** Gemma 4 E2B on a CPU reads the ship reliably and refuses what it should. But it
    does not carry a multi-step order: it says what it will do and stops.
    - Lumen's default local model is E2B because it fits most machines. For multi-step orders, use E4B or 12B where
      the hardware allows (neither was run here), a cloud model, or the typed console.
  - **Not measured:** every Gemma 4 run through Gemini's API ended in a quota or a timeout.
- **Live on a GPU** (Issue #526, not part of `build`):
  - **How it was run.** `LumenRuntimeLiveCheck gpu <empty game dir> <E4B gguf> [<processor llama-server>]`, on
    2026-10-24, on an HP Victus 16 running Windows 11. It has a Ryzen 7 8845HS with its integrated Radeon, and an RTX
    4070 Laptop GPU with 8,188 MiB and NVIDIA driver 617.14. The check:
    - scans the adapters;
    - downloads the Vulkan build through the service's own approved plan, SHA-256 checked;
    - starts `llama-server` through `LlamaServerSupervisor`.
  - **The scan** (1 s) found:
    - the RTX as discrete, with 8.0 GiB;
    - the Radeon as integrated, with 2.0 GiB reserved from main memory.
  - **The recommendation** was E4B with every layer on the RTX, and the Radeon set aside.
  - **The startup log** said `offloaded 43/43 layers to GPU` on `Vulkan0`, holding 3,150 MiB. Windows' own counter
    gave the process 3,170 MiB of dedicated GPU memory.
  - **Speed.** E4B Q4_0, `-c 8192`, a 2,152-token prompt, second run:

    | Where | Prompt tokens/s | Generated tokens/s |
    |---|---|---|
    | RTX 4070 Laptop GPU | 3,374 | 59.6 |
    | Radeon 780M (`--device Vulkan1`) | 502 | 17.6 |
    | Processor build, 14 threads | 113 | 12.1 |

  - **A tool call.** One request with an OpenAI-style `tools` array came back as a structured `tool_calls` entry.
  - **Privacy.** A request without the launch's key was refused (HTTP 401). The log at `-lv 4` held no prompt text.
  - **Re-run after the review fixes** (same machine and day, the scan's PowerShell fed on standard input).
    - The adapters, the recommendation, `43/43 layers` on `Vulkan0`, 3,170 MiB dedicated and the tool call were
      unchanged.
    - Speeds were lower than the first run, on the same machine:

      | Where | Prompt tokens/s | Generated tokens/s |
      |---|---|---|
      | RTX 4070 Laptop GPU | 2,698 | 49.0 |
      | Radeon 780M | 538 | 18.4 |
      | Processor build | 121 | 12.8 |

- **Live voice on Windows** (Issue #526, not part of `build`):
  - **How it was run.** `LumenVoiceLiveCheck` (see [Testing voice without a microphone](#testing-voice-without-a-microphone)),
    on 2026-10-24, on the same laptop. It ran against a copy of the owner's own install, unpacked the old way by
    Lumen's setup, and the owner's downloaded models.
  - **Before the fix.** `sherpa-onnx-version` printed ONNX Runtime 1.17.1, and Kokoro crashed with the API 28
    refusal, exit -1073741819: the owner's failure, reproduced.
  - **The repair.** It copied the three DLLs in 251 ms with nothing downloaded, and the next check found it ready.
    The version program then reported 1.28.2.
  - **The programs.**
    - Kokoro spoke "Lumen, raise shields." audibly, with no espeak data (its lexicons are enough).
    - The keyword spotter heard LUMEN in it.
    - Moonshine wrote "Lumen rays shields".
  - **Output.** The chime and a sentence played on the default output device, and each line reported played.
  - **The wake word**, on the WAV-microphone seam with Kokoro's voice:
    - all three ways of saying the order were taken;
    - the acknowledgement came only when "Lumen." was said and then left alone;
    - the speaker tee caught the chimes and the acknowledgement.
  - **Preview.** It reported played.
  - The times are in [How fast it is](#how-fast-it-is).

What has **not** been verified:

- In a real game client:
  - the Computer Station screen;
  - the overlay over a console;
  - push-to-talk;
  - the wake word, its Voice tab and its hand-over to push-to-talk.
- On a real machine's credential store: macOS Keychain, Secret Service and Windows DPAPI were exercised only through
  fake processes.
- **No person has spoken to Lumen yet.** Every wake word and order above came from Kokoro's voice in a WAV file.
  - On the laptop the checks ran on, the default microphone ("Microphone Array (AMD Audio Device)") delivered near
    digital silence in every format: peaks of 1 or 2 out of 32,768, even while its own speaker played a sentence
    beside it, with Windows reporting the device unmuted at full volume.
  - So speaker-to-microphone tests were not possible, and the microphone's real behaviour with a voice is unknown. The
    likely causes are the driver's noise suppression or echo cancellation, or a hardware mute. The silent-microphone
    message above exists for this case.
  - Also not measured: the wake word's real-world rate of missed and false wakes, how a real echo of the chime affects
    Moonshine, and how often a player starts talking over the acknowledgement.
- The Voice page drawn with the runtime's state, the preview's result and the chime and acknowledgement settings.
  Another part of Issue #526 owns that page.
- A GPU on Linux or macOS, an Intel or discrete AMD GPU, or Gemma 4 12B on any GPU: the GPU runs above were on one
  Windows laptop, with E2B and E4B only.
- How a model on the GPU that draws the game affects the game's frame time.

## Tactical targeting and scan focus

Use `weapons_designate` with the operating seat's own `contact_token`. The extra `aim` choices
`defense`, `support` and `ewar` select scanned groups. `disable_ship` starts with generation and
`spread_ship` distributes shots within that priority. Both are disable orders. Firing is a separate action.
Use `sensor_mode` with `mode=focus`, the Science seat's contact token and a region from 0 through 5.
Omitting the region returns focus to automatic selection. Science's MARK FOR TACTICAL is `sensor_mode` with
`mode=mark`, the contact token and the disclosed part's `subsystem_index`; without the index it clears the mark. The [playtest guide](../verification/tactical-holo/PLAYTEST.md)
lists the operator-only commands for comparing the server's observations with the console.

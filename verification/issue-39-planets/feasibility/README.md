# Issue #39 feasibility evidence (2026-10-15)

**Throwaway investigation, not the issue's acceptance prototype.** See
[`docs/planet-transition-research.md`](../../../docs/planet-transition-research.md) for limitations,
owner decisions, findings and remaining work. No production implementation is enabled by these files.

Base: `113c9649dd2171109a66fa5affb5e22051b7aa39` from `develop`.

- `measurements.json`: runtime context, measured values and hashes of the full local logs.
- `same-tick-player.txt`: excerpt of the initial run, including its engine client errors.
- `player-delayed-five-ticks.txt`: second run, player delayed five server ticks.
- `partial-prewarm-delayed-player.txt`: third run, also loading one world chunk and one shipyard column.
- `recovery.txt`: executed reproduction of three existing transaction defects.
- `*.txt` source archives: disposable probes, retained to make the evidence reproducible.

Recompute every reported command/screen duration and diagnostic count with:

```powershell
python3 verification/issue-39-planets/feasibility/analyze.py
```

It also checks full raw-log hashes and excerpt line numbers when those local logs are available;
otherwise it explicitly reports that only the archived excerpts were checked.

The log excerpts retain original line numbers. Full logs and fresh probe worlds remain in the ignored
local `build/issue39-probe/run-<timestamp>/` directories; they are not committed game saves. Four
duplicate-create log occurrences in the first run do not imply four unique bad packets.

## Repeating the native transfer probes on Windows

Requires the repository's pinned runtime dependencies, JDK 17 on PATH, Python 3 and a desktop OpenGL
session. The witness starts its own real client and hides its GLFW window. It creates a fresh flat
world below `build/issue39-probe` and terminates only that client. Run with **no concurrent Gradle or
other witness work**: it temporarily modifies generated `fabric.mod.json` and generated client classes,
restoring the metadata and removing its own class files in `finally`. It does not edit source assets,
normal worlds or a user's active game.

From the repository root in PowerShell:

```powershell
New-Item -ItemType Directory -Force build/issue39-probe | Out-Null
Copy-Item verification/issue-39-planets/feasibility/TransitionProbe.java.txt build/issue39-probe/TransitionProbe.java
Copy-Item verification/issue-39-planets/feasibility/run_probe.py.txt build/issue39-probe/run_probe.py
Copy-Item verification/issue-39-planets/feasibility/launch.init.gradle.txt build/issue39-probe/launch.init.gradle
.\gradlew.bat exportIssue39Launch --init-script build/issue39-probe/launch.init.gradle --console=plain
python3 build/issue39-probe/run_probe.py
python3 build/issue39-probe/run_probe.py --crew-delay 5
python3 build/issue39-probe/run_probe.py --crew-delay 5 --prewarm
```

The first command originally exited zero despite the engine's asynchronous duplicate-create errors.
After reviewing the raw log, the runner was corrected to reject that diagnostic even if its chest
checks succeed. The archived runner includes that correction; the initial evidence is a **failed
protocol probe**, never a clean acceptance pass. The delayed runs used the corrected runner.

The probe checks one chest slot and engine ID on the server. It does not count every hull block,
enumerate every client ship, validate Voidcraft identity or transport a real seated crew. It moves
a single test player separately. The prototype must add those independent assertions.

## Repeating the domain recovery reproduction

After exporting the launch classpath above, copy `RecoveryProbe.java.txt` to
`build/issue39-probe/RecoveryProbe.java`. This Python snippet compiles and runs it without modifying
Gradle's classes. It tests the existing pipeline, not a new recovery implementation.

```python
import json
import os
from pathlib import Path
import shutil
import subprocess

work = Path('build/issue39-probe').resolve()
classpath = json.loads((work / 'launch.json').read_text())['classpath']
java = shutil.which('java')
javac = str(Path(java).with_name('javac.exe'))

def quote(value):
    return '"' + str(value).replace('\\', '\\\\').replace('"', '\\"') + '"'

args = ['-proc:none', '-cp', classpath, '-d', work, work / 'RecoveryProbe.java']
(work / 'recovery-compile.args').write_text('\n'.join(map(quote, args)))
subprocess.run([javac, '@' + str(work / 'recovery-compile.args')], check=True)
args = ['-cp', str(work) + os.pathsep + classpath, 'RecoveryProbe']
(work / 'recovery-run.args').write_text('\n'.join(map(quote, args)))
subprocess.run([java, '@' + str(work / 'recovery-run.args')], check=True)
```

Exit zero means the three reported **defects were reproduced**. It is not a green crash-recovery test.
The injected engine state and saved transaction are independent in this domain reproduction. It
does not kill a Minecraft process or prove engine disk behavior; those remain live acceptance work.

"""Renders the tractor's sounds with the approved page's own sound code, so that they are the page's sounds.

    python tools/tractor/render_sounds.py HANDOFF_DIR BROWSER FFMPEG WORK_DIR

HANDOFF_DIR holds emitter3d/tb-sound.js from the tractor handoff; BROWSER is Edge or Chrome, run without a window and
with a profile of its own in WORK_DIR; FFMPEG writes the .ogg files. The page's chance is replaced by a fixed one, so that two runs give the same sounds.
"""
import base64
import http.server
import json
import math
import pathlib
import queue
import subprocess
import sys
import threading

import numpy as np

RATE = 44100
OUT = pathlib.Path(__file__).resolve().parents[2] / "modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/combat"
LOUDEST = 0.8
BEAT = 1 / 1.4
# name: seconds, the page's cues as [when, cue, options], and for a loop where it is cut and how long it lasts.
# The Graviton's own order of clunk, servo, field and cap is the page's (em.js, cuesNew).
SOUNDS = {
    "tractor_boot": (3.4, [[0, "engage", {}], [0, "clunk", {"n": 2}], [.27, "servo", {"low": 1}], [.684, "clunk", {}],
                           [.72, "field", {}], [1.08, "cap", {"n": 1}]], None),
    "tractor_charge": (3.6, [[0, "charge", {"to": 3}]], None),
    "tractor_charge_quick": (1.6, [[0, "charge", {"to": 1, "fast": 1}]], None),
    "tractor_fire": (2.4, [[0, "fire", {}]], None),
    "tractor_latch": (2.2, [[0, "latch", {}]], None),
    "tractor_hum": (9, [[0, "hum", {"until": 8.5, "k": 1}]], (2, 5)),
    "tractor_strain": (3.4, [[0, "warn", {}], [0, "groan", {"until": 3}]], None),
    "tractor_snap": (3, [[0, "snap", {}]], None),
    "tractor_trip": (3.6, [[0, "snap", {}], [.02, "vent", {"len": 2.6}], [.08, "sputter", {}],
                           [.15, "alarm", {"until": 1.8}]], None),
    "tractor_power_down": (4, [[0, "sputter", {}], [.5, "release", {}], [1.4, "field", {"down": 1}],
                               [1.8, "servo", {"low": 1}], [2.4, "clunk", {"n": 2}]], None),
    "tractor_close": (2, [[0, "field", {"down": 1}], [.4, "servo", {"low": 1}], [1, "clunk", {"n": 2}]], None),
    "tractor_release": (3, [[.4, "release", {}]], None),
    "tractor_push": (8, [[0, "push", {"until": 7.5}]], (BEAT * 3, BEAT * 4)),
    "tractor_reel": (9, [[0, "reel", {"until": 8.5}]], (2, 4)),
    "tractor_dock_clamp": (3, [[0, "clamp", {}]], None),
    "tractor_seek": (1, [[0, "beep", {"n": 2}]], None),
    "tractor_lock": (2, [[0, "lock", {}]], None),
    "tractor_hot": (1.4, [[0, "warn", {"hot": 1}]], None),
    "tractor_alarm": (2.4, [[0, "alarm", {"until": 1.68}]], None),
    "tractor_cough": (1.8, [[0, "cough", {}]], None),
    "tractor_surge": (6, [[0, "surge", {"until": 5.15}]], None),
    "tractor_lamps": (1.2, [[0, "lamps", {}]], None),
    "tractor_hum_second": (9, [[0, "hum", {"until": 8.5, "k": 2}]], (2, 5)),
    "tractor_tow": (13, [[0, "tow", {"until": 100}]], (4, 6)),
}
# tb-film.js's own thrust(t) of the Strake's engine, from the moment its surge begins: it burns, sputters and dies.
THRUST = """x=>{const t=x+30.95,z=(a,b,v)=>{const k=Math.max(0,Math.min(1,(v-a)/(b-a)));return k*k*(3-2*k)};
return t>36.1?0:z(30.95,31.5,t)*(1-z(35,36,t))*(t>35?(Math.sin(t*29)>-.1?1:.15):1)*2.5}"""
PAGE = """<!doctype html><meta charset=utf-8><script>%s</script><script>(async()=>{const out={};
for(const[n,[len,cues]]of Object.entries(%s)){let s=11;Math.random=()=>{s=s*16807%%2147483647;return s/2147483647};
const b=await TBS.render({END:len,cues:()=>cues,strainAt:()=>0,thrust:%s},%d),l=b.getChannelData(0),r=b.getChannelData(1),
f=new Float32Array(l.length);for(let i=0;i<l.length;i++)f[i]=(l[i]+r[i])/2;const u=new Uint8Array(f.buffer);let t='';
for(let i=0;i<u.length;i+=32768)t+=String.fromCharCode(...u.subarray(i,i+32768));out[n]=btoa(t)}
await fetch('/',{method:'POST',body:JSON.stringify(out)})})()</script>"""


def seamless(sound, start, length):
    """A piece that ends where it begins: what follows its end is faded into its start."""
    first, count, fade = round(start * RATE), round(length * RATE), round(0.35 * RATE)
    piece = sound[first:first + count].copy()
    after = sound[first + count:first + count + fade]
    k = np.linspace(0, 1, fade)
    # What repeats adds up, what is noise does not: a fade between the two that keeps both even.
    piece[:fade] = piece[:fade] * np.sin(k * math.pi / 2) + after * np.cos(k * math.pi / 2)
    return piece


def play(browser, profile, page):
    """Shows the page to a browser without a window, on this computer alone, and waits for what it sends back."""
    sent = queue.Queue()

    class Desk(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(page)

        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
            self.send_response(204)
            self.end_headers()
            sent.put(body)

        def log_message(self, *_):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Desk)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    shown = subprocess.Popen([browser, "--headless=new", "--disable-gpu", "--no-first-run",
                              f"--user-data-dir={profile}", f"http://127.0.0.1:{server.server_port}/"],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        return sent.get(timeout=100)
    finally:
        shown.terminate()
        server.shutdown()


def main(handoff, browser, ffmpeg, work):
    work = pathlib.Path(work).resolve()
    work.mkdir(parents=True, exist_ok=True)
    code = (pathlib.Path(handoff) / "emitter3d/tb-sound.js").read_text(encoding="utf-8")
    own = "const k=pk>0?.316/pk:1;"
    assert code.count(own) == 1, "the page's levelling is not where it was"
    code = code.replace(own, "const k=1;")
    page = PAGE % (code, json.dumps({n: v[:2] for n, v in SOUNDS.items()}), THRUST, RATE)
    rendered = play(browser, work / "profile", page.encode())
    sounds = {}
    for name, data in json.loads(rendered).items():
        sound = np.frombuffer(base64.b64decode(data), dtype="<f4").astype(float)
        loop = SOUNDS[name][2]
        sounds[name] = seamless(sound, *loop) if loop else sound
    level = LOUDEST / max(np.abs(s).max() for s in sounds.values())
    OUT.mkdir(parents=True, exist_ok=True)
    for name, sound in sounds.items():
        # The page's order of loudness, drawn closer together: its quietest is lost beside a ship's engines.
        sound = sound * level * (LOUDEST / np.abs(sound * level).max()) ** 0.4
        if not SOUNDS[name][2]:
            loud = np.nonzero(np.abs(sound) > 0.0008)[0]
            sound = sound[:min(len(sound), loud[-1] + RATE // 20)]
            tail = min(len(sound), RATE // 10)
            sound[-tail:] *= np.linspace(1, 0, tail)
        subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-", "-map_metadata",
                        "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact", "-c:a", "libvorbis", "-q:a", "3", str(OUT / (name + ".ogg"))],
                       input=sound.astype("<f4").tobytes(), check=True)
        size = (OUT / (name + ".ogg")).stat().st_size
        print(f"{name:22} {len(sound) / RATE:5.2f} s  peak {np.abs(sound).max():.2f}  rms {np.sqrt((sound ** 2).mean()):.3f}  {size} bytes")


if __name__ == "__main__":
    main(*sys.argv[1:])

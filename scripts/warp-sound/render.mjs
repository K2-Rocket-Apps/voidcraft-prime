// The bridge demo Movie's normal-warp sound, rendered for the game: the Movie's own score() and synth() (copied as they
// stand into movie-synth.js), run with the Movie's settings for one ship's normal warp, then cut into the pieces the
// game plays at its own moments, filtered as the Movie filters them (1500 Hz aboard, 9000 Hz outside).
//
//   node scripts/warp-sound/render.mjs OUT_DIR [n|t|m]      n the normal warp (the default), t transwarp, m Riptide; writes WAVs; ffmpeg -c:a libvorbis -q:a 10 makes the game's OGGs
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import {fileURLToPath} from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const out = process.argv[2] || here;
fs.mkdirSync(out, {recursive: true});
const KIND = process.argv[3] || 'n';
if (!['n', 't', 'm'].includes(KIND)) throw new Error('n, t or m, not ' + KIND);

// The Movie's state for this story: one ship, one kind of warp, the trip (no invasion), as its page sets it.
const prelude = `
const cl=(v,a=0,b=1)=>Math.max(a,Math.min(b,v)),ez=(a,b,v)=>{v=cl((v-a)/(b-a));return v*v*(3-2*v)},lerp=(a,b,k)=>a+(b-a)*k,bump=(t,a,b,c,d)=>ez(a,b,t)*(1-ez(c,d,t));
const SR=22050,J=6,D=37;let fw=null,kind='${KIND}',story='trip',N=1,rip=true,END=44,SHOT=[],FLY=0,FIGHT=1e9,GONE=0,TOUCH=0,RIP=0,IN=0;
const trip=()=>fw?fw==='trip':story==='trip',arm=()=>{END=44};
const dj=n=>n*(kind==='n'?.55:kind==='m'?.2:.34),dd=n=>n*(kind==='n'?.6:kind==='m'?.42:.14);
`;
const ctx = {};
vm.createContext(ctx);
vm.runInContext(prelude + fs.readFileSync(path.join(here, 'movie-synth.js'), 'utf8')
    + '\nglobalThis.render=()=>{const g=synth();let x;do x=g.next();while(!x.done);return x.value};', ctx);
const [M] = ctx.render();
const SYN = 22050, SR = 48000, J = 6, D = 37, END = 44;

// The Movie's playback (movie.js sound()): the synth's buffer at 22050 Hz, a lowpass (1500 Hz aboard, "Your ship";
// 9000 Hz outside, "Outside"), a gain ramped to 0.8 over 40 ms, into sound.js's desk: glue compressor, the 0.608 trim,
// the limiter and the soft ceiling. Rendered by a Web Audio implementation, as a browser would.
const {OfflineAudioContext} = await import('node-web-audio-api');
async function master(cutoff) {
  const n = Math.ceil((END + 0.6) * SR);
  const ac = new OfflineAudioContext(1, n, SR);
  const buf = ac.createBuffer(1, M.length, SYN);
  buf.copyToChannel(Float32Array.from(M), 0); // M was made in the vm, another realm
  const src = ac.createBufferSource();
  src.buffer = buf;
  const lp = ac.createBiquadFilter();
  lp.type = 'lowpass';
  lp.frequency.value = cutoff;
  const g = ac.createGain();
  g.gain.setValueAtTime(0, 0);
  g.gain.linearRampToValueAtTime(0.8, 0.04);
  const comp = (th, r, a, l) => {
    const c = ac.createDynamicsCompressor();
    c.threshold.value = th; c.knee.value = 0; c.ratio.value = r; c.attack.value = a; c.release.value = l;
    return c;
  };
  const glue = comp(-12, 2.5, 0.006, 0.22), fix = ac.createGain(), lim = comp(-6, 20, 0.001, 0.12);
  fix.gain.value = 0.608;
  const top = ac.createWaveShaper(), curve = new Float32Array(1025);
  for (let i = 0; i < 1025; i++) {
    const x = i / 512 - 1, a = Math.abs(x);
    curve[i] = Math.sign(x) * (a < 0.8 ? a : 0.8 + 0.17 * Math.tanh((a - 0.8) / 0.17));
  }
  top.curve = curve;
  src.connect(lp); lp.connect(g); g.connect(glue); glue.connect(fix); fix.connect(lim); lim.connect(top);
  top.connect(ac.destination);
  src.start(0);
  const out = await ac.startRendering();
  return out.getChannelData(0).slice();
}
const aboard = await master(1500), outside = await master(9000);

function cut(src, a, b, fadeIn = 0.03, fadeOut = 0.6) {
  const s = src.slice(Math.round(a * SR), Math.round(b * SR));
  const fi = Math.round(fadeIn * SR), fo = Math.round(fadeOut * SR);
  for (let i = 0; i < fi; i++) s[i] *= i / fi;
  for (let i = 0; i < fo; i++) s[s.length - 1 - i] *= i / fo;
  return s;
}

// A seamless loop: its tail laid over its head.
function loop(src, a, len, xf) {
  const s = src.slice(Math.round(a * SR), Math.round((a + len + xf) * SR));
  const n = Math.round(len * SR), x = Math.round(xf * SR), o = s.slice(0, n);
  for (let i = 0; i < x; i++) {
    const k = i / x;
    o[i] = s[n + i] * Math.cos(k * Math.PI / 2) + s[i] * Math.sin(k * Math.PI / 2);
  }
  return o;
}

function wav(name, s) {
  const b = Buffer.alloc(44 + s.length * 2);
  b.write('RIFF', 0); b.writeUInt32LE(36 + s.length * 2, 4); b.write('WAVEfmt ', 8);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22); b.writeUInt32LE(SR, 24);
  b.writeUInt32LE(SR * 2, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34); b.write('data', 36);
  b.writeUInt32LE(s.length * 2, 40);
  for (let i = 0; i < s.length; i++) b.writeInt16LE(Math.round(Math.max(-1, Math.min(1, s[i])) * 32767), 44 + i * 2);
  fs.writeFileSync(path.join(out, name + '.wav'), b);
  console.log(name, (s.length / SR).toFixed(2) + ' s');
}

if (KIND === 'n') {
  // Aboard. The spin-up: the rise as the bow is drawn, the snap 3.0 s in (the drive's 3 s spin-up), its zip and boom.
  wav('warp_movie_engage', cut(aboard, J - 3.0, J + 4.5));
  // Under warp: the bed between the jump and the drop-out, looped.
  wav('warp_movie_transit', loop(aboard, J + 9, 10, 1.5));
  // The drop-out: its rise 1.6 s before, the zip and boom as the net catches her, and the pad after, to the Movie's end.
  wav('warp_movie_drop_out', cut(aboard, D - 1.6, END + 0.4, 0.3, 1.0));
  // Outside, at her hull: the departure (0.6 s of lead into the jump) and the arrival.
  // Outside, the departure is played when her spin-up starts (the ENGAGE event, 3 s before the snap), and the arrival
  // when she drops out, so each lines up with the moment the Movie's own track has it.
  wav('warp_movie_depart', cut(outside, J - 3.0, J + 4.0));
  wav('warp_movie_arrive', cut(outside, D - 0.15, D + 4.45));
} else if (KIND === 'm') {
  // Riptide (the Movie calls it the mix). Aboard: her light winds up from 3.1 s before she dives; the ride, looped from
  // where the Movie has nothing else in it; the stream closing round her, 4.3 s in, and letting go; the way up and out.
  wav('riptide_movie_engage', cut(aboard, J - 3.1, J + 4.5));
  wav('riptide_movie_transit', loop(aboard, 20, 6.5, 1.2));
  wav('riptide_movie_stream', cut(aboard, 12.5, 19.5, 0.3, 1.5));
  wav('riptide_movie_release', cut(aboard, 27.95, 30.95, 0.03, 1.2));
  wav('riptide_movie_drop_out', cut(aboard, D - 1.6, END + 0.4, 0.3, 1.0));
  // Outside: going, from the first of her light; the far end rising (the OPENING event); and her coming up.
  wav('riptide_movie_depart', cut(outside, J - 3.1, J + 4.0));
  wav('riptide_movie_open', cut(outside, D - 2.4, D - 0.32, 0.2, 0.12));
  wav('riptide_movie_arrive', cut(outside, D - 0.3, D + 4.45));
} else {
  // Transwarp. Aboard: space cracks as the drive's 3.4 s run-up starts, the tunnel has her at J; the tunnel's own drone,
  // looped; the way out, whose rise starts 3 s before she is through it.
  wav('transwarp_movie_engage', cut(aboard, J - 3.4, J + 4.5));
  wav('transwarp_movie_transit', loop(aboard, J + 9, 14, 2));
  wav('transwarp_movie_drop_out', cut(aboard, D - 3.0, END + 0.4, 0.3, 1.0));
  // Outside: going, from the moment space cracks; the far end cracking, 2.4 s before she is through (the OPENING event);
  // and her bursting out of it, whenever she does.
  wav('transwarp_movie_depart', cut(outside, J - 3.4, J + 4.0));
  wav('transwarp_movie_open', cut(outside, D - 2.4, D - 0.02, 0.2, 0.12));
  wav('transwarp_movie_arrive', cut(outside, D - 0.05, D + 4.45));
}

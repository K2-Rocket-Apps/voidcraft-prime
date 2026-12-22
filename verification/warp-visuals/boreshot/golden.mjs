// Writes the numbers WarpConductorTest and WarpOutsideConductorTest hold the Java port to, by running the
// prototype's own conductor.js and outside.js (Boreshot). Run it from anywhere:
//
//   node verification/warp-visuals/boreshot/golden.mjs          writes both files
//   node verification/warp-visuals/boreshot/golden.mjs --check  exits 1 when either file differs from the JavaScript
//
// One line a frame: "in" with the inputs, a bar, then every output that is not zero.
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const source = ['conductor.js', 'outside.js'].map(f => readFileSync(join(here, f), 'utf8')).join('\n');
// outside.js also builds its WebGL buffers as it loads: nothing here draws, so every call answers null.
const gl = new Proxy({}, { get: () => () => null });
const { conduct, conductOutside } = new Function('gl', 'prog', 'G', 'norm', 'cubeBuf',
    source + '\nreturn { conduct, conductOutside };')(gl, () => null, () => '', v => v, null);

const num = v => String(Number(Number(v).toPrecision(7)));
const line = (inputs, values) => 'in ' + inputs.map(v => typeof v === 'string' ? v : num(v)).join(' ') + ' | '
    + Object.entries(values).map(([k, v]) => [k, [].concat(v)]).filter(([, v]) => v.some(x => x !== 0))
        .map(([k, v]) => k + '=' + v.map(num).join(',')).join(' ');
const clamp = x => Math.min(1, Math.max(0, x));

// stage t clock charge progress duration turb emergency reducedMotion reducedFlash colourSafe
function inside(stage, t, { charge = 1, progress = 1, duration = 34, turb = -1 } = {}, em = 0, rm = 0, rf = 0, cs = 0) {
    const clock = { charge: 40, spin: 54, transit: 57, exit: 57 + duration }[stage] + t;
    const u = conduct({ stage, t, clock, charge, progress, duration, turb, emergency: !!em, rm: !!rm, rf: !!rf,
        cs: !!cs, seed: 0, pulse0: 0 });
    const row = Math.floor(u.z), open = u.muzOpen || 0;
    return line([stage, t, clock, charge, progress, duration, turb, em, rm, rf, cs], {
        // the five the prototype's main.js works out as it sets the uniforms
        row, rowShare: u.z - row, end: u.endAbs !== undefined ? u.endAbs - row : u.end,
        halo: u.starlit ? 0 : 1 - open, core: u.starlit ? 0 : (u.core || clamp(u.muz * 3)) * (1 - open),
        Lz: u.Lz, R: u.R, open: u.open, wave: u.wave, place: u.place, gap: u.gap, roll: u.roll, time: u.time,
        calm: u.calm, emg: u.emg, fog: u.fog, deep: u.deep, void: u.void, F: u.F, G: u.G, S: u.S, A: u.A,
        muz: u.muz, muzS: u.muzS, aim: u.aim, grv: u.grv, pulse: u.pulse, lit: u.lit, heat: u.heat,
        trace: u.trace, traceT: u.traceT, flash: u.flash, front: u.front, rim: u.rim, expo: u.expo,
        alpha: u.alpha, debris: u.debris, debrisT: u.debrisT, cabF: u.cabF, cabS: u.cabS, cab: u.cab,
        shake: u.shake, fov: u.fov });
}

const lines = ['# written by: node verification/warp-visuals/boreshot/golden.mjs',
    '# in stage t clock charge progress duration turb emergency reducedMotion reducedFlash colourSafe | outputs'];
for (const c of [0, .3, .95]) lines.push(inside('charge', c * 14, { charge: c }));
for (const t of [0, .3, .7, 1.1, 1.6, 2.1, 2.5, 2.9, 3]) lines.push(inside('spin', t, { progress: 0 }));
for (const t of [0, .03, .12, .3, .75, 2.2, 6, 12, 20, 27, 33.9]) lines.push(inside('transit', t, { progress: t / 34 }));
for (const x of [.05, .5, 1, 1.5]) lines.push(inside('transit', 17 + x, { progress: .5, turb: x }));
for (const t of [0, .1, .2, .36, .45, .47, .52, .8, 1.2, 1.6, 2.1]) lines.push(inside('exit', t));
for (const [em, rm, rf, cs] of [[1, 0, 0, 0], [0, 1, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1], [1, 1, 0, 0], [1, 0, 1, 1]]) {
    lines.push(inside('charge', 7, { charge: .5 }, em, rm, rf, cs));
    for (const t of [.7, 2.1, 2.9]) lines.push(inside('spin', t, { progress: 0 }, em, rm, rf, cs));
    for (const t of [.1, 1.2, 15]) lines.push(inside('transit', t, { progress: t / 34 }, em, rm, rf, cs));
    lines.push(inside('transit', 17.6, { progress: .52, turb: .6 }, em, rm, rf, cs));
    for (const t of [.2, .47, 1]) lines.push(inside('exit', t, {}, em, rm, rf, cs));
}

const FIRE = { depart: 10.5, arrive: 3 };
// direction, seconds since the shot, emergency reducedMotion reducedFlash colourSafe
function outside(dir, T, em = 0, rm = 0, rf = 0, cs = 0) {
    const s = conductOutside({ dir, t: FIRE[dir] + T, emergency: !!em, rm: !!rm, rf: !!rf, cs: !!cs });
    const values = { arr: s.arr ? 1 : 0, build: s.build, lock: s.lock, glow: s.glow, shot: s.shot, fade: s.fade,
        ship: s.ship, F: s.F, G: s.G, S: s.S, C: s.C, door: s.door, litC: s.litC, litZ: s.litZ, litR: s.litR,
        cards: s.cards.length };
    s.cards.forEach((c, i) => {
        if (c.col2.some(v => v !== 1)) throw new Error('a card with a second colour that is not white');
        values['card' + i] = [c.kind, ...c.b0, ...c.b1, ...c.col, ...c.A];
    });
    return line([dir, T, em, rm, rf, cs], values);
}
const seen = ['# written by: node verification/warp-visuals/boreshot/golden.mjs',
    '# in direction seconds-since-the-shot emergency reducedMotion reducedFlash colourSafe | outputs'];
for (const T of [-8, -2.2, -1.2, -.6, -.1, 0, .03, .12, .26, .5, 1.1, 3]) seen.push(outside('depart', T));
for (const T of [-2.4, -1.2, -.3, -.04, 0, .05, .2, .6, 1.3, 4]) seen.push(outside('arrive', T));
for (const [em, rm, rf, cs] of [[1, 0, 0, 0], [0, 1, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1], [1, 0, 1, 1]]) {
    for (const T of [-.1, .2, .8]) { seen.push(outside('depart', T, em, rm, rf, cs)); }
    for (const T of [-.04, .2, .8]) { seen.push(outside('arrive', T, em, rm, rf, cs)); }
}

let wrong = false;
for (const [name, text] of [['golden-inside.txt', lines], ['golden-outside.txt', seen]]) {
    const path = join(here, name), body = text.join('\n') + '\n';
    if (process.argv.includes('--check')) {
        const same = readFileSync(path, 'utf8').replaceAll('\r\n', '\n') === body;
        wrong ||= !same;
        console.log((same ? 'same    ' : 'DIFFERS ') + name);
    } else {
        writeFileSync(path, body);
        console.log('wrote ' + name + ': ' + (text.length - 2) + ' frames, ' + body.length + ' bytes');
    }
}
process.exit(wrong ? 1 : 0);

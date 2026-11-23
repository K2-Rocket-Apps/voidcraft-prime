// Shared bay helpers: light behaviour + the default Endeavour/Strake gameplay timelines.
VD.bayOrder = ['closed_idle', 'power_up', 'unlock', 'open', 'cradle_raise', 'cradle_release', 'approach_lights',
  'cradle_capture', 'clamp', 'close', 'fault_emergency'];
const off = () => 0, on = () => 1;
VD.chase = (N, L, t, width) => (i) => { const ph = ((t / L) - i / N + 1) % 1; return ph < (width || 0.18) ? 1 : 0.06; };
// light pose: guide lamps (ordered for the chase), beacons (spin + lamp), status lamps, seal strips
VD.bayLightPose = function (p, s, t) {
  const B = VD.BAY;
  B.guide.forEach((g, i) => { const b = Math.max(0, s.guideFn ? s.guideFn(i, B.guide.length) : 0); p[g] = { scale: [b, b, b] }; });
  B.beacons.forEach((b, i) => { p[b] = { rotation: [0, (s.spin || 0) + i * 45, 0] }; const v = s.beacon || 0; p[b + '_lamp'] = { scale: [v, v, v] }; });
  B.status.forEach((b) => { const v = s.status == null ? 0.6 : s.status; p[b] = { scale: [v, v, v] }; });
  (B.seals || []).forEach((b) => { const v = (s.status == null ? 0.6 : s.status) * (1 - Math.min(1, s.seal == null ? 0 : s.seal)); p[b] = { scale: [v, 1, v] }; });
  return p;
};
const spinAt = (rate) => (t) => rate * t;
// default (Endeavour family, Strake) timelines; state keys: bolt, drop, open, lift, clamp, capture
VD.bayDefaultAnims = function (len) {
  len = Object.assign({ power_up: 2, unlock: 1.2, open: 2.5, cradle_raise: 2, cradle_release: 1.2, approach_lights: 1.6, cradle_capture: 1.4, clamp: 1, close: 3, fault_emergency: 1, closed_idle: 4 }, len || {});
  const OPEN = { bolt: 1, drop: 1, open: 1 }, UP = Object.assign({ lift: 1 }, OPEN);
  const L = len;
  return {
    closed_idle: { len: L.closed_idle, loop: true, segs: [['clamp', 0.85, L.closed_idle * 0.4, L.closed_idle * 0.5], ['clamp', 1, L.closed_idle * 0.5, L.closed_idle * 0.6]], lights: (t, l) => ({ status: 0.6 + 0.12 * Math.sin(2 * Math.PI * t / l), guideFn: off, beacon: 0, spin: 0, seal: 0 }) },
    power_up: { len: L.power_up, segs: [['lift', 0.04, 0.3, 0.7], ['lift', 0, 0.7, 1.1]],
      lights: (t) => ({ status: t < 0.25 ? 0.6 : t < 0.4 ? 1.4 : t < 0.5 ? 0.3 : 1, beacon: 0, spin: 0, seal: 0,
        guideFn: (i, n) => (Math.abs(t - (0.7 + i * (0.9 / n))) < 0.12 ? 1 : 0) }) },
    unlock: { len: L.unlock, segs: [['bolt', 1, 0, L.unlock * 0.45], ['drop', 1, L.unlock * 0.35, L.unlock]],
      lights: (t, l, s) => ({ status: 1, beacon: 1, spin: spinAt(360)(t), guideFn: off, seal: s.drop }) },
    open: { len: L.open, start: { bolt: 1, drop: 1 }, segs: [['open', 1, 0, L.open]],
      lights: (t) => ({ status: 1, beacon: 1, spin: spinAt(360)(t), guideFn: off, seal: 1 }) },
    cradle_raise: { len: L.cradle_raise, start: OPEN, segs: [['lift', 1, 0.1, L.cradle_raise - 0.1]],
      lights: (t) => ({ status: 1, beacon: 1, spin: spinAt(360)(t), guideFn: off, seal: 1 }) },
    cradle_release: { len: L.cradle_release, start: UP, segs: [['clamp', 0, 0.1, L.cradle_release * 0.55]],
      lights: (t, l) => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: () => Math.min(1, Math.max(0, (t - l * 0.5) / (l * 0.4))) }) },
    approach_lights: { len: L.approach_lights, loop: true, start: Object.assign({ clamp: 0 }, UP),
      lights: (t, l) => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: VD.chase(VD.BAY.guide.length, l, t) }) },
    cradle_capture: { len: L.cradle_capture, start: Object.assign({ clamp: 0 }, UP), segs: [['capture', 1, 0, L.cradle_capture * 0.65]],
      lights: () => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: on }) },
    clamp: { len: L.clamp, start: Object.assign({ clamp: 0, capture: 1 }, UP), segs: [['clamp', 1, 0, L.clamp * 0.5], ['capture', 0, L.clamp * 0.5, L.clamp]],
      lights: (t, l) => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: () => Math.max(0, 1 - t / l) }) },
    close: { len: L.close, start: UP, segs: [['lift', 0, 0, L.close * 0.33], ['open', 0, L.close * 0.33, L.close * 0.8], ['drop', 0, L.close * 0.8, L.close * 0.92], ['bolt', 0, L.close * 0.86, L.close]],
      lights: (t, l, s) => ({ status: t > l * 0.9 ? 0.6 + 0.4 * (l - t) / (l * 0.1) : 1, beacon: t < l * 0.92 ? 1 : 0, spin: spinAt(360)(t), guideFn: off, seal: s.drop }) },
    fault_emergency: { len: L.fault_emergency, loop: true, segs: [0, 1, 2, 3].map((q) => ['bolt', q % 2 ? 0 : 0.6, q * L.fault_emergency / 4, (q + 1) * L.fault_emergency / 4]).concat([['lift', 0.04, 0, 0.12], ['lift', 0, 0.12, 0.3], ['lift', 0.04, 0.5, 0.62], ['lift', 0, 0.62, 0.8]]),
      lights: (t, l) => ({ status: (t % 0.5) < 0.25 ? 1.5 : 0.15, beacon: (t % 0.25) < 0.125 ? 1.35 : 0.45, spin: 720 * t / l * l, guideFn: off, seal: 0 }) },
  };
};
return { ok: true };

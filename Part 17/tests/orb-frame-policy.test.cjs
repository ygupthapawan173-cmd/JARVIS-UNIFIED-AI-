const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const html = readFileSync(path.join(__dirname, '../app/src/main/assets/orb.html'), 'utf8');
const start = html.indexOf('let last=performance.now();');
const end = html.indexOf('\ndocument.querySelectorAll("[data-s]")', start);
assert(start >= 0 && end > start, 'production orb loop not found');
const loop = html.slice(start, end);

function fixture() {
  let now = 0, sequence = 0, renders = 0;
  const frames = new Map(), deltas = [], handlers = {};
  const context = vm.createContext({
    performance: {now: () => now},
    document: {hidden: false, addEventListener: (event, cb) => handlers[event] = cb},
    requestAnimationFrame: cb => { frames.set(++sequence, cb); return sequence; },
    cancelAnimationFrame: id => frames.delete(id),
    updateOrb: dt => deltas.push(dt),
    updateParticles: () => {},
    renderer: {render: () => renders++},
    scene: {}, camera: {}
  });
  vm.runInContext(loop, context);
  function tick(time) {
    now = time;
    const pending = [...frames.entries()];
    frames.clear();
    for (const [, fn] of pending) fn(now);
    assert(frames.size <= 1, 'duplicate animation schedules');
  }
  return {
    tick, sync: () => context.syncFrames(), active: value => context.setActive(value),
    saver: value => context.setPowerSaving(value),
    hide: value => { context.document.hidden = value; handlers.visibilitychange(); },
    renders: () => renders, pending: () => frames.size, deltas
  };
}
for (const rate of [60, 90, 120]) {
  let normal = fixture(); normal.sync();
  for (let i = 1; i <= rate; i++) normal.tick(i * 1000 / rate);
  assert.equal(normal.renders(), rate);
  let saving = fixture(); saving.saver(true); saving.sync();
  for (let i = 1; i <= rate; i++) saving.tick(i * 1000 / rate);
  assert.equal(saving.renders(), 30);
  assert(saving.deltas.every(dt => dt >= 0 && dt <= .05));
}
const changing = fixture();
changing.sync(); changing.sync(); assert.equal(changing.pending(), 1);
changing.tick(17); assert.equal(changing.renders(), 1);
changing.saver(true); changing.tick(34); assert.equal(changing.renders(), 1);
changing.tick(51); assert.equal(changing.renders(), 2);
changing.saver(false); changing.tick(68); assert.equal(changing.renders(), 3);
changing.active(false); assert.equal(changing.pending(), 0);
changing.tick(10000); assert.equal(changing.renders(), 3);
changing.active(true); assert.equal(changing.pending(), 1);
changing.tick(10017); assert.equal(changing.renders(), 4);
assert(changing.deltas.at(-1) < .02, 'resume must reset elapsed time');
changing.hide(true); assert.equal(changing.pending(), 0);
changing.tick(20000); assert.equal(changing.renders(), 4);
changing.hide(false); assert.equal(changing.pending(), 1);
changing.tick(20016); assert.equal(changing.renders(), 5);
console.log('Production orb loop: 60/90/120Hz cadence, mode transitions and visibility lifecycle passed.');

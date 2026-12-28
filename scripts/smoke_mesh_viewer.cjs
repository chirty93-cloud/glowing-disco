// Run with Node and Playwright Chromium. Only the Android event sink is replaced.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const { chromium } = require('playwright');

const root = path.join(__dirname, '../app/src/main/assets/renderer');
const mime = { html: 'text/html', js: 'application/javascript', wasm: 'application/wasm', data: 'application/octet-stream' };

async function checkTouch(page) {
  const cdp = await page.context().newCDPSession(page);
  const send = (type, points) => cdp.send('Input.dispatchTouchEvent', {
    type, touchPoints: points.map(([x, y], id) => ({ x, y, id }))
  });
  await page.evaluate(() => {
    window.inputs = [];
    for (const type of ['mousedown', 'mousemove', 'mouseup', 'wheel', 'click']) {
      Module.canvas.addEventListener(type, e => inputs.push([type, e.clientX, e.clientY, e.deltaY]));
    }
  });
  const read = () => page.evaluate(() => inputs.splice(0));
  await send('touchStart', [[60, 120]]);
  await send('touchMove', [[63, 123]]);
  assert.deepEqual(await read(), [], 'A resting finger must not start a drag');
  await send('touchCancel', []);
  for (const [from, to] of [[60, 100], [100, 60]]) {
    const pair = r => [[180 - r, 300], [180 + r, 300]];
    await send('touchStart', pair(from));
    await send('touchMove', pair(to));
    await send('touchEnd', []);
    const events = await read();
    assert.equal(events.length, 4);
    assert.ok(events.every(([kind, , , dy]) => kind === 'wheel' && dy * (to - from) < 0));
  }
  await send('touchStart', [[60, 120]]);
  await send('touchMove', [[170, 120]]);
  await send('touchEnd', []);
  const drag = await read();
  assert.equal(drag[drag.length - 1][0], 'mouseup');
  assert.equal(drag[drag.length - 1][1], 84, '110px swipe should produce a 24px drag');
  assert.equal(drag.filter(([type]) => type === 'mousedown').length, 1);
  assert.ok(!drag.some(([type]) => type === 'click'));
  await cdp.detach();
}

async function check(browser, direct) {
  let truncate = true;
  const server = http.createServer((req, res) => {
    const name = path.basename(req.url);
    const file = path.join(root, name);
    if (!req.url.startsWith('/renderer/') || !fs.existsSync(file) || !fs.statSync(file).isFile()) {
      res.writeHead(404).end();
      return;
    }
    res.setHeader('Content-Type', mime[path.extname(name).slice(1)]);
    res.setHeader('Cache-Control', 'no-store');
    if (truncate && name === 'index.data') res.end('incomplete');
    else fs.createReadStream(file).pipe(res);
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const page = await browser.newPage({ hasTouch: true, viewport: direct ? { width: 640, height: 320 } : { width: 360, height: 600 } });
  page.setDefaultTimeout(90000);
  try {
    await page.addInitScript(disableWorker => {
      if (disableWorker) {
        window.Worker = undefined;
        // Recreate an Android layout pass where the viewport is known but the
        // canvas has no height yet. Pointer input must wait for real bounds.
        document.addEventListener('DOMContentLoaded', () => {
          // Android WebView may also resolve viewport units to zero on the
          // overflow-hidden ancestors. Leave this rule in place for the test.
          const pageStyle = document.createElement('style');
          pageStyle.textContent = 'html, body { height: 0 }';
          document.head.appendChild(pageStyle);
          const style = document.createElement('style');
          style.textContent = '#canvas { height: 0 !important }';
          document.head.appendChild(style);
          requestAnimationFrame(function restoreLayout() {
            if (!window.Module?.ctx) return requestAnimationFrame(restoreLayout);
            requestAnimationFrame(() => style.remove());
          });
        });
      }
      window.events = [];
      window.AndroidBridge = { onEvent: raw => window.events.push(JSON.parse(raw)) };
    }, direct);
    const url = 'http://127.0.0.1:' + server.address().port + '/renderer/viewer.html';
    const waitFor = async type => {
      const result = await page.waitForFunction(expected =>
        window.events.find(e => [expected, 'unsupported', 'timeout', 'error'].includes(e.type)), type);
      const event = await result.jsonValue();
      assert.equal(event.type, type, JSON.stringify(event));
      return event;
    };
    await page.goto(url);
    assert.match((await waitFor('error')).reason, /incomplete/);
    truncate = false;
    await page.reload();
    const ready = await waitFor('ready');
    assert.equal(await page.evaluate(() =>
      document.elementFromPoint(innerWidth / 2, innerHeight / 2) === Module.canvas),
      true, 'The viewport must show the canvas, including after a zero-height layout');
    assert.equal(ready.selection, 5);
    assert.equal(ready.supportsBodyMorphs, true);
    const model = direct ? 'man' : 'female_new';
    const settings = await page.evaluate(id => {
      const bridge = window.MagicPoserBridge;
      bridge.syncInitialCharacter(id, 'naked', null, null, [0.25],
        { grid: true, sky: true, sportswear: true, brightness: 0, giStrength: 0 }, 'first');
      const state = [wasm.GetGridLines(), wasm.GetBrightness(), wasm.GetGIStrength()];
      bridge.setGrid(false);
      bridge.setBrightness(0.7);
      bridge.setGiStrength(0.4);
      return [...state, wasm.GetGridLines(), window.getBodyPartMorphValues()[0]];
    }, model);
    assert.deepEqual(settings, [1, 0, 0, 0, 0.25]);
    assert.equal((await waitFor('morphLocked')).modelId, model);
    // After idle, editing a slider must schedule a draw even without canvas input.
    await page.evaluate(() => {
      window.drawn = 0;
      const afterFrame = Module.postMainLoop;
      Module.postMainLoop = () => { afterFrame?.(); window.drawn++; };
    });
    await page.waitForTimeout(650);
    const previous = await page.evaluate(id => {
      const frames = window.drawn;
      window.MagicPoserBridge.setBodyPartMorphValues([-0.5], id);
      return frames;
    }, model);
    await page.waitForFunction(count => window.drawn > count, previous);
    if (direct) {
      // Two identical models must be distinguished by scene ID, even after framing.
      await page.evaluate(() => {
        MagicPoserBridge.addModel('man', true, 'second');
        MagicPoserBridge.setBodyPartMorphValues([0.75], 'man');
      });
      await page.waitForFunction(() => getBodyMorphTargetStatus() === 'locked');
      await page.waitForTimeout(800);
      for (const [x, id, chest] of [[140, 'first', -0.5], [320, 'second', 0.75]]) {
        await page.touchscreen.tap(x, 128);
        await page.waitForFunction(id =>
          events.some(e => e.type === 'characterSelected' && e.characterId === id), id, { timeout: 8000 });
        assert.equal(await page.evaluate(() => getBodyPartMorphValues()[0]), chest);
      }
    }
    if (!direct) await checkTouch(page);
    const glError = await page.evaluate(() => {
      const gl = document.querySelector('canvas').getContext('webgl2');
      const code = gl.getError();
      gl.getExtension('WEBGL_lose_context').loseContext();
      return code;
    });
    assert.equal(glError, 0);
    assert.match((await waitFor('error')).reason, /context lost/);
    assert.equal(await page.evaluate(() => window.MagicPoserBridge.ready()), false);
    console.log('Mesh View passed with ' + (direct ? 'direct loading' : 'worker loading'));
  } finally {
    await page.close();
    server.close();
  }
}

(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH,
    args: ['--enable-unsafe-swiftshader']
  });
  try {
    await check(browser, false);
    await check(browser, true);
  } finally {
    await browser.close();
  }
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});

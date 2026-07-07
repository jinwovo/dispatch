// Capture the P3b mid-route re-dispatch → docs/demo/replan.gif + replan.png
// App must be on :8100. Flow: 25 stops / 4 vehicles → live sim → inject a new order
// mid-run (#btn-order) → clock freezes ("재배차 중") → routes redraw + visited ✓ marks.
const { chromium } = require('playwright');
const { PNG } = require('pngjs');
const { GIFEncoder, quantize, applyPalette } = require('gifenc');
const fs = require('fs');
const path = require('path');

const URL = 'http://localhost:8100/';
const OUT = 'C:/workspace/16_projectC/docs/demo';
const W = 860, H = 640;
const DELAY = 500; // GIF frame delay (ms)

(async () => {
  fs.mkdirSync(OUT, { recursive: true });
  const browser = await chromium.launch({
    headless: true,
    args: ['--use-gl=angle', '--use-angle=swiftshader', '--ignore-gpu-blocklist',
           '--enable-unsafe-swiftshader', '--no-sandbox'],
  });
  const page = await browser.newPage({ viewport: { width: W, height: H } });
  await page.goto(URL, { waitUntil: 'load' });
  await page.waitForFunction(() => {
    const c = document.getElementById('count');
    return c && c.textContent.includes('선택');
  }, { timeout: 20000 });
  await page.waitForTimeout(2500); // basemap tiles render

  await page.$eval('#vehicles', el => { el.value = '4'; el.dispatchEvent(new Event('input', { bubbles: true })); });
  await page.click('#btn-random');
  await page.waitForTimeout(900);
  await page.click('#btn-sim');
  await page.waitForFunction(() => {
    const s = window.map.getSource('route');
    return s && s._data && s._data.features && s._data.features.length > 0;
  }, { timeout: 30000 });

  // clean hero framing: dim background points, hide selection dots, frame the routes
  await page.evaluate(() => {
    try { window.map.setPaintProperty('pts', 'circle-opacity', 0.3); } catch (e) {}
    try { window.map.setLayoutProperty('selected', 'visibility', 'none'); } catch (e) {}
    try { window.map.setPaintProperty('route-line', 'line-width', 6); } catch (e) {}
    if (window.routeBounds) {
      try { window.map.fitBounds(window.routeBounds, { padding: 80, duration: 700 }); } catch (e) {}
    }
  });
  await page.waitForTimeout(6000); // let vehicles visit a few stops → ✓ marks will show on replan

  const gif = GIFEncoder();
  const frame = async () => {
    const png = PNG.sync.read(await page.screenshot());
    const data = new Uint8Array(png.data);
    const palette = quantize(data, 256);
    gif.writeFrame(applyPalette(data, palette), png.width, png.height, { palette, delay: DELAY });
  };

  for (let i = 0; i < 4; i++) { await frame(); await page.waitForTimeout(DELAY); } // vehicles moving

  await page.click('#btn-order'); // 🆕 new order → pulse marker + "재배차 중…"
  await page.waitForTimeout(150);
  // frozen while the solver runs — identical frames, so 3 are enough regardless of solve time
  for (let i = 0; i < 3; i++) { await frame(); await page.waitForTimeout(600); }
  await page.waitForFunction(() => {
    const r = document.getElementById('result');
    return r && (r.innerText.includes('🆕') || r.innerText.includes('재배차 실패'));
  }, { timeout: 90000 });
  const failed = await page.evaluate(() => document.getElementById('result').innerText.includes('재배차 실패'));
  if (failed) throw new Error('replan failed: ' + await page.evaluate(() => document.getElementById('result').innerText));
  const diag = await page.evaluate(() => ({
    done: document.querySelectorAll('.donemark').length,
    veh: document.querySelectorAll('.veh').length,
    stops: document.querySelectorAll('.stopnum').length,
    result: (document.getElementById('result') || {}).innerText,
  }));
  console.log('DIAG', JSON.stringify(diag));
  await page.waitForTimeout(400);
  await page.screenshot({ path: path.join(OUT, 'replan.png') }); // still: routes redrawn + ✓
  for (let i = 0; i < 10; i++) { await frame(); await page.waitForTimeout(DELAY); } // new routes in motion

  gif.finish();
  fs.writeFileSync(path.join(OUT, 'replan.gif'), Buffer.from(gif.bytes()));
  await browser.close();
  console.log('GIF MB:', (fs.statSync(path.join(OUT, 'replan.gif')).size / 1048576).toFixed(2));
  console.log('done → docs/demo/{replan.png, replan.gif}');
})().catch(e => { console.error('CAPTURE ERR', e); process.exit(1); });

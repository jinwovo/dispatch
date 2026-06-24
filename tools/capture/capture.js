// Capture the live dispatch map → docs/demo/dispatch.png + live-dispatch.gif
// Run with PLAYWRIGHT_BROWSERS_PATH set to the local browsers dir; app must be on :8100.
const { chromium } = require('playwright');
const { PNG } = require('pngjs');
const { GIFEncoder, quantize, applyPalette } = require('gifenc');
const fs = require('fs');
const path = require('path');

const URL = 'http://localhost:8100/';
const OUT = 'C:/workspace/16_projectC/docs/demo';
const W = 860, H = 560;
const FRAMES = 14, DELAY = 500;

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
  await page.click('#btn-sim');               // start live simulation (draws routes + spawns vehicles)
  await page.waitForFunction(() => {
    const s = window.map.getSource('route');
    return s && s._data && s._data.features && s._data.features.length > 0;
  }, { timeout: 25000 });
  await page.waitForTimeout(2000); // vehicles spawn + move a bit

  // dim the 1000 background points + frame the routes for a clean hero shot
  const diag = await page.evaluate(() => {
    try { window.map.setPaintProperty('pts', 'circle-opacity', 0.3); } catch (e) {}
    try { window.map.setLayoutProperty('selected', 'visibility', 'none'); } catch (e) {}
    try { window.map.setPaintProperty('route-line', 'line-width', 6); } catch (e) {}
    if (window.routeBounds) {
      try { window.map.fitBounds(window.routeBounds, { padding: 80, duration: 700 }); } catch (e) {}
    }
    const src = window.map.getSource('route');
    const data = src && src._data;
    return {
      routeFeatures: data && data.features ? data.features.length : -1,
      vehMarkers: document.querySelectorAll('.veh').length,
      stopMarkers: document.querySelectorAll('.stopnum').length,
    };
  });
  console.log('DIAG', JSON.stringify(diag));
  await page.waitForTimeout(1600);

  await page.screenshot({ path: path.join(OUT, 'dispatch.png') });

  const gif = GIFEncoder();
  for (let i = 0; i < FRAMES; i++) {
    const png = PNG.sync.read(await page.screenshot());
    const data = new Uint8Array(png.data);
    const palette = quantize(data, 256);
    const index = applyPalette(data, palette);
    gif.writeFrame(index, png.width, png.height, { palette, delay: DELAY });
    await page.waitForTimeout(DELAY);
  }
  gif.finish();
  fs.writeFileSync(path.join(OUT, 'live-dispatch.gif'), Buffer.from(gif.bytes()));

  await browser.close();
  console.log('GIF MB:', (fs.statSync(path.join(OUT, 'live-dispatch.gif')).size / 1048576).toFixed(2));
  console.log('done → docs/demo/{dispatch.png, live-dispatch.gif}');
})().catch(e => { console.error('CAPTURE ERR', e); process.exit(1); });

// Screenshot a local HTML file to PNG (for carbon-style result cards).
// usage: node shot.js <htmlPath> <outPath> [selector]
const { chromium } = require('playwright');
(async () => {
  const [, , htmlPath, outPath, selector] = process.argv;
  const browser = await chromium.launch({ headless: true, args: ['--no-sandbox'] });
  const page = await browser.newPage({ viewport: { width: 800, height: 600 }, deviceScaleFactor: 2 });
  await page.goto('file:///' + htmlPath.replace(/\\/g, '/'));
  await page.waitForTimeout(400);
  const el = selector ? await page.$(selector) : null;
  await (el || page).screenshot({ path: outPath });
  await browser.close();
  console.log('shot →', outPath);
})().catch(e => { console.error(e); process.exit(1); });

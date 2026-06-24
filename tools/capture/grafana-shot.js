const { chromium } = require('playwright');
(async () => {
  const url = 'http://localhost:3003/d/dispatch/dispatch-ops?kiosk&theme=dark&from=now-15m&to=now';
  const browser = await chromium.launch({ headless: true, args: ['--no-sandbox'] });
  const page = await browser.newPage({ viewport: { width: 1300, height: 720 }, deviceScaleFactor: 1.5 });
  await page.goto(url, { waitUntil: 'networkidle' });
  await page.waitForTimeout(8000); // panels query Prometheus + render
  await page.screenshot({ path: 'C:/workspace/16_projectC/docs/demo/grafana.png' });
  await browser.close();
  console.log('grafana shot done');
})().catch(e => { console.error(e); process.exit(1); });

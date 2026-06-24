const shapefile = require('shapefile');
const proj4 = require('proj4');
const fs = require('fs');

// EPSG:5186 (Korea 2000 / Central Belt 2010) -> WGS84
const SRC = '+proj=tmerc +lat_0=38 +lon_0=127 +k=1 +x_0=200000 +y_0=600000 +ellps=GRS80 +units=m +no_defs';
const base = 'C:/workspace/16_projectC/data/nodelink/extracted/MOCT_LINK';
const OUT = 'C:/workspace/16_projectC/data/nodelink/seoul-links.json';

function flatten(coords, acc) {
  if (typeof coords[0] === 'number') { acc.push(coords); return; }
  for (const c of coords) flatten(c, acc);
}

(async () => {
  const src = await shapefile.open(base + '.shp', base + '.dbf');
  const out = [];
  let total = 0;
  let minLat = 99, maxLat = -99, minLng = 999, maxLng = -999;
  while (true) {
    const r = await src.read();
    if (r.done) break;
    total++;
    const id = r.value.properties.LINK_ID;
    const p3 = parseInt(String(id).slice(0, 3), 10);
    if (!(p3 >= 100 && p3 <= 124)) continue; // Seoul districts
    const pts = [];
    flatten(r.value.geometry.coordinates, pts);
    let sx = 0, sy = 0;
    for (const pt of pts) { const w = proj4(SRC, 'WGS84', pt); sx += w[0]; sy += w[1]; }
    const lng = sx / pts.length, lat = sy / pts.length;
    out.push({ id: String(id), lat: +lat.toFixed(6), lng: +lng.toFixed(6), rank: parseInt(r.value.properties.ROAD_RANK, 10) || 999 });
    if (lat < minLat) minLat = lat; if (lat > maxLat) maxLat = lat;
    if (lng < minLng) minLng = lng; if (lng > maxLng) maxLng = lng;
  }
  fs.writeFileSync(OUT, JSON.stringify(out));
  console.log('total national links:', total, '| seoul links:', out.length);
  console.log('seoul bbox  lat', minLat.toFixed(3), '~', maxLat.toFixed(3), ' lng', minLng.toFixed(3), '~', maxLng.toFixed(3));
  console.log('out file MB:', (fs.statSync(OUT).size / 1048576).toFixed(2));
  console.log('sample:', JSON.stringify(out.slice(0, 3)));
})().catch(e => console.error('ERR', e));

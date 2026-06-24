const shapefile = require('shapefile');
const proj4 = require('proj4');

// EPSG:5186 (Korea 2000 / Central Belt 2010) — matches MOCT_LINK.prj
const SRC = '+proj=tmerc +lat_0=38 +lon_0=127 +k=1 +x_0=200000 +y_0=600000 +ellps=GRS80 +units=m +no_defs';
const WGS = 'WGS84';
const base = 'C:/workspace/16_projectC/data/nodelink/extracted/MOCT_LINK';

(async () => {
  const src = await shapefile.open(base + '.shp', base + '.dbf');
  for (let i = 0; i < 3; i++) {
    const r = await src.read();
    if (r.done) break;
    const f = r.value;
    console.log('PROPS:', JSON.stringify(f.properties));
    const g = f.geometry;
    let pt = g.coordinates[0];
    while (Array.isArray(pt[0])) pt = pt[0];
    console.log('geom:', g.type, 'srcPt:', pt, '-> wgs:', proj4(SRC, WGS, pt));
  }
})().catch(e => console.error('ERR', e));

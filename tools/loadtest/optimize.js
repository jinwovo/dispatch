import http from 'k6/http';
import { check } from 'k6';

// Optimization-path load test: the TDVRP solver is CPU-bound (N^2 real-road matrix + 2-opt),
// so this runs at modest concurrency. App run with TOPIS off → pure solver throughput.
export const options = {
  scenarios: {
    optimize: {
      executor: 'ramping-vus',
      startVUs: 1,
      stages: [
        { duration: '8s', target: 2 },
        { duration: '16s', target: 4 },
        { duration: '6s', target: 0 },
      ],
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<10000'],
    http_req_failed: ['rate<0.05'],
  },
};

const PTS = [
  { lat: 37.5066, lng: 127.0474, name: 'p1' },
  { lat: 37.4985, lng: 127.0239, name: 'p2' },
  { lat: 37.5252, lng: 127.0241, name: 'p3' },
  { lat: 37.5093, lng: 127.0256, name: 'p4' },
  { lat: 37.4979, lng: 127.0276, name: 'p5' },
  { lat: 37.5172, lng: 127.0473, name: 'p6' },
  { lat: 37.5045, lng: 127.0490, name: 'p7' },
  { lat: 37.4954, lng: 127.0312, name: 'p8' },
];

export default function () {
  const res = http.post(
    'http://localhost:8100/api/optimize',
    JSON.stringify({ points: PTS, departAt: '18:00' }),
    { headers: { 'Content-Type': 'application/json' }, timeout: '20s' },
  );
  check(res, { 'status 200': r => r.status === 200 });
}

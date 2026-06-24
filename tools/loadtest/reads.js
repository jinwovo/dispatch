import http from 'k6/http';
import { check } from 'k6';

// Read-path load test: nearest-N spatial query (PostGIS GiST KNN) under high concurrency.
export const options = {
  scenarios: {
    reads: {
      executor: 'ramping-vus',
      startVUs: 5,
      stages: [
        { duration: '10s', target: 40 },
        { duration: '15s', target: 40 },
        { duration: '5s', target: 0 },
      ],
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<300'],
    http_req_failed: ['rate<0.01'],
  },
};

export default function () {
  const lat = (37.49 + Math.random() * 0.05).toFixed(5);
  const lng = (127.02 + Math.random() * 0.06).toFixed(5);
  const res = http.get(`http://localhost:8100/api/delivery-points/near?lat=${lat}&lng=${lng}&limit=10`);
  check(res, { 'status 200': r => r.status === 200 });
}

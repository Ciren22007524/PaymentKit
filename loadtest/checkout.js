// k6 load test for the PaymentKit cashier in mock mode.
// Run against a local instance only; never point this at LINE Pay or ECPay sandboxes.
//   CASHIER_PASSWORD=... k6 run loadtest/checkout.js
// Optional: BASE_URL (default http://127.0.0.1:8080)
import http from 'k6/http';
import encoding from 'k6/encoding';
import { check, fail } from 'k6';
import { Trend, Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://127.0.0.1:8080';
const PASSWORD = __ENV.CASHIER_PASSWORD || fail('Set CASHIER_PASSWORD to the cashier password the demo was started with');
const AUTH = { Authorization: 'Basic ' + encoding.b64encode(`cashier:${PASSWORD}`) };

const createDuration = new Trend('create_duration', true);
const payDuration = new Trend('pay_duration', true);
const paidTransactions = new Counter('paid_transactions');

export const options = {
  scenarios: {
    // Many different transactions: throughput and latency of create + pay.
    checkout: {
      executor: 'ramping-vus',
      exec: 'checkout',
      startVUs: 0,
      stages: [
        { duration: '10s', target: 50 },
        { duration: '30s', target: 50 },
        { duration: '5s', target: 0 },
      ],
    },
    // One transaction, many simultaneous pay requests: must still end PAID without errors.
    duplicate_pay: {
      executor: 'per-vu-iterations',
      exec: 'duplicatePay',
      vus: 10,
      iterations: 20,
      startTime: '50s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
    'pay_duration{scenario:checkout}': ['p(95)<500'],
  },
};

// Each VU keeps its own cookie jar, so one session and CSRF token per VU is enough.
let csrf = null;
function headers() {
  if (!csrf) {
    const res = http.get(`${BASE_URL}/api/session`, { headers: AUTH, tags: { name: 'session' } });
    if (res.status !== 200) fail(`GET /api/session returned ${res.status}`);
    const body = res.json();
    csrf = { [body.csrfHeader]: body.csrfToken };
  }
  return Object.assign({ 'Content-Type': 'application/json' }, AUTH, csrf);
}

function create() {
  const res = http.post(`${BASE_URL}/api/transactions`, JSON.stringify({ amount: 85 }),
    { headers: headers(), tags: { name: 'create' } });
  createDuration.add(res.timings.duration);
  check(res, { 'create: 201': (r) => r.status === 201 });
  return res.json('id');
}

function payRequest(id) {
  return ['POST', `${BASE_URL}/api/transactions/${id}/pay`, JSON.stringify({ oneTimeKey: 'mock-approved' }),
    { headers: headers(), tags: { name: 'pay' } }];
}

export function checkout() {
  const id = create();
  if (!id) return;
  const res = http.request(...payRequest(id));
  payDuration.add(res.timings.duration);
  if (check(res, { 'pay: PAID': (r) => r.status === 200 && r.json('status') === 'PAID' })) paidTransactions.add(1);
}

export function duplicatePay() {
  const id = create();
  if (!id) return;
  const responses = http.batch(Array.from({ length: 20 }, () => payRequest(id)));
  check(responses, {
    'duplicate pay: every response is PAYMENT_PENDING or PAID': (rs) =>
      rs.every((r) => r.status === 200 && ['PAYMENT_PENDING', 'PAID'].includes(r.json('status'))),
  });
  const final = http.get(`${BASE_URL}/api/transactions/${id}`, { headers: headers(), tags: { name: 'get' } });
  check(final, { 'duplicate pay: transaction ends PAID': (r) => r.json('status') === 'PAID' });
}

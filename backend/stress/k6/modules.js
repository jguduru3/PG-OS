// PG Control step-wise stress test, one module at a time.
//
//   k6 run -e MODULE=rent -e BASE_URL=http://localhost:8080 stress/k6/modules.js
//
// Each run steps through increasing concurrency (STEPS, default 10,25,50,100 VUs),
// STEP_SECONDS each, with no think time beyond THINK seconds, so every VU behaves
// like many real users. Metrics are tagged per step (scenario) so the summary shows
// how latency and errors change as load rises.
//
// Data comes from stress/sql/seed.sql: orgs 1000..(1000+ORGS-1), owner mobile
// 9<org id padded to 9>, PIN 4826, tenant magic token 'loadtest-tenant-token-<id>'.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import exec from 'k6/execution';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const MODULE = __ENV.MODULE || 'mixed';
const ORGS = parseInt(__ENV.ORGS || '1000', 10);
const ORG0 = 1000;
const PIN = '4826';
const STEPS = (__ENV.STEPS || '10,25,50,100').split(',').map((s) => parseInt(s, 10));
const STEP_SECONDS = parseInt(__ENV.STEP_SECONDS || '30', 10);
const THINK = parseFloat(__ENV.THINK || '0.1');
const OUT = __ENV.OUT || `stress/results/${MODULE}.json`;

const businessErrors = new Counter('business_errors');
const writeLatency = new Trend('write_latency', true);

// ---------- options: one constant-VU scenario per step, run back to back ----------
const scenarios = {};
STEPS.forEach((vus, i) => {
  scenarios[`step_${String(vus).padStart(3, '0')}vu`] = {
    executor: 'constant-vus',
    vus,
    duration: `${STEP_SECONDS}s`,
    startTime: `${i * (STEP_SECONDS + 2)}s`,
    gracefulStop: '5s',
  };
});
const thresholds = {
  http_req_failed: ['rate<0.01'],
  checks: ['rate>0.99'],
  http_req_duration: ['p(95)<800'],
};
for (const name of Object.keys(scenarios)) {
  thresholds[`http_req_duration{scenario:${name}}`] = ['p(95)<1500'];
  thresholds[`http_reqs{scenario:${name}}`] = ['count>0'];
  thresholds[`http_req_failed{scenario:${name}}`] = ['rate<0.05'];
}
// per-endpoint latency appears in the summary only when it has a threshold
const ENDPOINTS = [
  'GET /api/beds/empty',
  'GET /api/dashboard',
  'GET /api/expenses',
  'GET /api/expenses/by-category',
  'GET /api/food/cost-per-plate',
  'GET /api/food/menu',
  'GET /api/food/plates',
  'GET /api/insights',
  'GET /api/invoices',
  'GET /api/invoices/reminders',
  'GET /api/payments/pending',
  'GET /api/properties',
  'GET /api/properties/{id}/beds',
  'GET /api/receipts/{id}/html',
  'GET /api/requests',
  'GET /api/tenant-app/invoices',
  'GET /api/tenant-app/me',
  'GET /api/tenant-app/menu',
  'GET /api/tenant-app/receipts',
  'GET /api/tenants',
  'GET /api/tenants/search',
  'GET /api/tenants/{id}',
  'GET /api/tenants/{id}/hra',
  'GET /api/tenants/{id}/receipts',
  'GET /api/tenants?filter',
  'POST /api/auth/login',
  'POST /api/auth/tenant',
  'POST /api/expenses',
  'POST /api/food/purchases',
  'POST /api/invoices/{id}/mark-paid',
  'POST /api/payments/{id}/reject',
  'POST /api/requests/{id}/done',
  'POST /api/requests/{id}/start',
  'POST /api/tenant-app/invoices/{id}/claim',
  'POST /api/tenant-app/requests',
  'POST /api/tenants',
  'POST /api/tenants/{id}/move-out',
  'PUT /api/tenant-app/meals',
];
for (const n of ENDPOINTS) thresholds[`http_req_duration{name:${n}}`] = ['p(95)<5000'];
export const options = { scenarios, thresholds, summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'], setupTimeout: '120s' };

// ---------- helpers ----------
const JSON_H = { 'Content-Type': 'application/json' };
function auth(token, extra) { return Object.assign({ Authorization: `Bearer ${token}` }, extra || {}); }
function get(path, token, name) { return http.get(BASE + path, { headers: auth(token), tags: { name: name || path } }); }
function post(path, body, token, name) {
  const r = http.post(BASE + path, body === null ? null : JSON.stringify(body), { headers: auth(token, JSON_H), tags: { name: name || path } });
  writeLatency.add(r.timings.duration, { name: name || path });
  return r;
}
function put(path, body, token, name) {
  const r = http.put(BASE + path, JSON.stringify(body), { headers: auth(token, JSON_H), tags: { name: name || path } });
  writeLatency.add(r.timings.duration, { name: name || path });
  return r;
}
function pick(arr) { return arr[Math.floor(Math.random() * arr.length)]; }
function ok(r, name, statuses) {
  const allowed = statuses || [200];
  const pass = check(r, { [`${name} status ${allowed.join('/')}`]: (x) => allowed.indexOf(x.status) >= 0 });
  if (!pass) {
    businessErrors.add(1, { name });
    if (__ENV.DEBUG) console.log(`FAIL ${name} ${r.status} ${r.request.method} ${r.url} ${String(r.body).slice(0, 160)}`);
  }
  return pass;
}
function orgMobile(org, prefix) { return prefix + String(org).padStart(9, '0'); }

function login(mobile) {
  const r = http.post(`${BASE}/api/auth/login`, JSON.stringify({ mobile, pin: PIN }), { headers: JSON_H, tags: { name: 'POST /api/auth/login' } });
  ok(r, 'login');
  return r.status === 200 ? r.json('token') : null;
}
function tenantLogin(tenantId) {
  const r = http.post(`${BASE}/api/auth/tenant`, JSON.stringify({ token: `loadtest-tenant-token-${tenantId}` }), { headers: JSON_H, tags: { name: 'POST /api/auth/tenant' } });
  ok(r, 'tenant login');
  return r.status === 200 ? r.json('token') : null;
}

// Per-VU state: each VU acts for one PG organisation (spread over all seeded orgs).
const S = {};
function ctx() {
  if (S.owner) return S;
  S.org = ORG0 + ((exec.vu.idInTest * 7919) % ORGS);
  const tok = login(orgMobile(S.org, '9'));
  if (!tok) throw new Error('login failed');
  S.owner = tok;
  S.props = get('/api/properties', S.owner, 'GET /api/properties').json().map((p) => p.id);
  const t = get('/api/tenants?size=200', S.owner, 'GET /api/tenants').json();
  S.tenants = t.items.filter((x) => x.status !== 'LEFT').map((x) => x.id);
  S.tenantTokens = {};
  return S;
}
function tenantToken(id) {
  if (!S.tenantTokens[id]) S.tenantTokens[id] = tenantLogin(id);
  return S.tenantTokens[id];
}
function fy() {
  const d = new Date();
  const y = d.getMonth() + 1 >= 4 ? d.getFullYear() : d.getFullYear() - 1;
  return `${y}-${String((y + 1) % 100).padStart(2, '0')}`;
}
const TERMS = ['ravi', 'kumar', 'anita', 'reddy', '101', '203', 'priya', 'rao', '9876', 'sharma'];

// ---------- module workloads ----------
const modules = {
  auth() {
    const org = ORG0 + Math.floor(Math.random() * ORGS);
    login(orgMobile(org, Math.random() < 0.7 ? '9' : '8'));
    const c = ctx();
    const tid = pick(c.tenants);
    tenantLogin(tid);
  },

  beds() {
    const c = ctx();
    ok(get(`/api/properties/${pick(c.props)}/beds`, c.owner, 'GET /api/properties/{id}/beds'), 'bed board');
    ok(get('/api/beds/empty', c.owner, 'GET /api/beds/empty'), 'empty beds');
  },

  tenants() {
    const c = ctx();
    const roll = Math.random();
    if (roll < 0.35) ok(get(`/api/tenants?filter=${pick(['ALL', 'UNPAID', 'ID_PENDING', 'NOTICE'])}&size=50`, c.owner, 'GET /api/tenants?filter'), 'tenant list');
    else if (roll < 0.65) ok(get(`/api/tenants/search?q=${pick(TERMS)}`, c.owner, 'GET /api/tenants/search'), 'search');
    else if (roll < 0.92) ok(get(`/api/tenants/${pick(c.tenants)}`, c.owner, 'GET /api/tenants/{id}'), 'tenant detail');
    else {
      // fill an empty bed then move the tenant out again (keeps the dataset stable)
      const empty = get(`/api/beds/empty?propertyId=${pick(c.props)}`, c.owner, 'GET /api/beds/empty').json();
      if (!empty.length) return;
      const bed = pick(empty);
      const r = post('/api/tenants', { bedId: bed.bedId, name: 'Load Tester', phone: '9' + String(Math.floor(Math.random() * 1e9)).padStart(9, '0') }, c.owner, 'POST /api/tenants');
      if (ok(r, 'add tenant', [201, 409])) {
        if (r.status === 201) ok(post(`/api/tenants/${r.json('id')}/move-out`, { depositRefunded: true }, c.owner, 'POST /api/tenants/{id}/move-out'), 'move out');
      }
    }
  },

  rent() {
    const c = ctx();
    const roll = Math.random();
    if (roll < 0.3) {
      ok(get(`/api/invoices?status=${pick(['UNPAID', 'PAID', 'PARTIAL'])}&size=50`, c.owner, 'GET /api/invoices'), 'invoice list');
    } else if (roll < 0.75) {
      if (!c.unpaid || !c.unpaid.length) {
        c.unpaid = get('/api/invoices?status=UNPAID&size=200', c.owner, 'GET /api/invoices').json().items.map((i) => i.id)
          .concat(get('/api/invoices?status=PARTIAL&size=200', c.owner, 'GET /api/invoices').json().items.map((i) => i.id));
      }
      if (!c.unpaid.length) return;
      // ₹1 partial payments: every call creates a payment, a numbered receipt and an audit row
      const r = post(`/api/invoices/${pick(c.unpaid)}/mark-paid`, { amount: 1, method: 'CASH' }, c.owner, 'POST /api/invoices/{id}/mark-paid');
      ok(r, 'mark paid', [200, 409]);
    } else if (roll < 0.9) {
      ok(get('/api/payments/pending', c.owner, 'GET /api/payments/pending'), 'pending');
    } else {
      ok(get('/api/invoices/reminders', c.owner, 'GET /api/invoices/reminders'), 'remind all');
    }
  },

  receipts() {
    const c = ctx();
    const tid = pick(c.tenants);
    const list = get(`/api/tenants/${tid}/receipts`, c.owner, 'GET /api/tenants/{id}/receipts');
    ok(list, 'receipt list');
    const items = list.status === 200 ? list.json() : [];
    if (items.length) ok(get(`/api/receipts/${pick(items).id}/html`, c.owner, 'GET /api/receipts/{id}/html'), 'receipt html');
    ok(get(`/api/tenants/${tid}/hra?fy=${fy()}`, c.owner, 'GET /api/tenants/{id}/hra'), 'hra');
  },

  food() {
    const c = ctx();
    const pid = pick(c.props);
    const roll = Math.random();
    if (roll < 0.5) ok(get(`/api/food/plates?propertyId=${pid}`, c.owner, 'GET /api/food/plates'), 'plates');
    else if (roll < 0.7) ok(get(`/api/food/menu?propertyId=${pid}`, c.owner, 'GET /api/food/menu'), 'menu');
    else if (roll < 0.8) ok(get(`/api/food/cost-per-plate?propertyId=${pid}`, c.owner, 'GET /api/food/cost-per-plate'), 'cost per plate');
    else if (roll < 0.9) ok(post('/api/food/purchases', { propertyId: pid, item: 'Vegetables', amount: 850 }, c.owner, 'POST /api/food/purchases'), 'purchase', [201]);
    else {
      const tok = tenantToken(pick(c.tenants));
      const d = new Date(Date.now() + 86400000 * (1 + Math.floor(Math.random() * 10))).toISOString().slice(0, 10);
      ok(put('/api/tenant-app/meals', { date: d, meal: pick(['BREAKFAST', 'LUNCH', 'DINNER']), skip: Math.random() < 0.7 }, tok, 'PUT /api/tenant-app/meals'), 'meal skip', [200, 400]);
    }
  },

  expenses() {
    const c = ctx();
    const roll = Math.random();
    if (roll < 0.4) ok(post('/api/expenses', { propertyId: pick(c.props), category: pick(['FOOD', 'ELECTRICITY', 'MAINTENANCE', 'CLEANING', 'OTHER']), amount: 500 + Math.floor(Math.random() * 5000), details: 'load' }, c.owner, 'POST /api/expenses'), 'add expense', [201]);
    else if (roll < 0.75) ok(get('/api/expenses?size=50', c.owner, 'GET /api/expenses'), 'list expenses');
    else ok(get('/api/expenses/by-category', c.owner, 'GET /api/expenses/by-category'), 'by category');
  },

  requests() {
    const c = ctx();
    const roll = Math.random();
    if (roll < 0.5) {
      const tok = tenantToken(pick(c.tenants));
      const r = http.post(`${BASE}/api/tenant-app/requests`, { category: pick(['WATER', 'WIFI', 'CLEANING', 'ELECTRICITY']), description: 'Load test: please check' },
        { headers: auth(tok), tags: { name: 'POST /api/tenant-app/requests' } });
      writeLatency.add(r.timings.duration, { name: 'POST /api/tenant-app/requests' });
      if (ok(r, 'raise request', [201, 409]) && r.status === 201) {
        const id = r.json('id');
        ok(post(`/api/requests/${id}/start`, null, c.owner, 'POST /api/requests/{id}/start'), 'start');
        ok(post(`/api/requests/${id}/done`, null, c.owner, 'POST /api/requests/{id}/done'), 'done');
      }
    } else {
      ok(get(`/api/requests?status=${pick(['OPEN', 'IN_PROGRESS', 'DONE'])}&size=50`, c.owner, 'GET /api/requests'), 'request list');
    }
  },

  insights() {
    const c = ctx();
    if (Math.random() < 0.6) ok(get(Math.random() < 0.5 ? '/api/dashboard' : `/api/dashboard?propertyId=${pick(c.props)}`, c.owner, 'GET /api/dashboard'), 'dashboard');
    else ok(get('/api/insights', c.owner, 'GET /api/insights'), 'insights');
  },

  tenantapp() {
    const c = ctx();
    const tid = pick(c.tenants);
    const tok = tenantToken(tid);
    const roll = Math.random();
    if (roll < 0.3) ok(get('/api/tenant-app/me', tok, 'GET /api/tenant-app/me'), 'me');
    else if (roll < 0.5) ok(get('/api/tenant-app/invoices', tok, 'GET /api/tenant-app/invoices'), 'my invoices');
    else if (roll < 0.65) ok(get('/api/tenant-app/receipts', tok, 'GET /api/tenant-app/receipts'), 'my receipts');
    else if (roll < 0.8) ok(get('/api/tenant-app/menu', tok, 'GET /api/tenant-app/menu'), 'menu', [200, 403]);
    else {
      // "I've paid" -> staff rejects (keeps the invoice open so the loop can repeat)
      const inv = get('/api/tenant-app/invoices', tok, 'GET /api/tenant-app/invoices').json().find((i) => i.status === 'UNPAID' || i.status === 'PARTIAL');
      if (!inv) return;
      const r = post(`/api/tenant-app/invoices/${inv.id}/claim`, { reference: 'UTR' + Date.now() }, tok, 'POST /api/tenant-app/invoices/{id}/claim');
      if (ok(r, 'claim', [200, 409]) && r.status === 200) {
        ok(post(`/api/payments/${r.json('paymentId')}/reject`, { reason: 'load test' }, c.owner, 'POST /api/payments/{id}/reject'), 'reject', [200, 409]);
      }
    }
  },
};

// Realistic day mix: mostly reads, owners and caretakers checking, some payments.
const MIX = [
  ['insights', 0.15], ['beds', 0.1], ['tenants', 0.2], ['rent', 0.2], ['receipts', 0.05],
  ['food', 0.1], ['expenses', 0.05], ['requests', 0.05], ['tenantapp', 0.1],
];
modules.mixed = function () {
  let r = Math.random();
  for (const [m, w] of MIX) { if ((r -= w) <= 0) return modules[m](); }
  return modules.tenants();
};

export default function () {
  try {
    modules[MODULE]();
  } catch (e) {
    // a failed request already counted as an error; drop cached state and retry next iteration
    businessErrors.add(1, { name: 'script' });
    delete S.owner;
  }
  if (THINK > 0) sleep(THINK);
}

// ---------- summary: compact console table + JSON file for the report ----------
export function handleSummary(data) {
  const steps = Object.keys(scenarios);
  const rows = steps.map((s) => {
    const d = data.metrics[`http_req_duration{scenario:${s}}`];
    const n = data.metrics[`http_reqs{scenario:${s}}`];
    const f = data.metrics[`http_req_failed{scenario:${s}}`];
    return {
      step: s, vus: scenarios[s].vus,
      requests: n ? n.values.count : 0,
      rps: n ? +(n.values.count / STEP_SECONDS).toFixed(1) : 0,
      p50: d ? +d.values.med.toFixed(1) : null,
      p95: d ? +d.values['p(95)'].toFixed(1) : null,
      p99: d ? +d.values['p(99)'].toFixed(1) : null,
      max: d ? +d.values.max.toFixed(1) : null,
      errorRate: f ? +(f.values.rate * 100).toFixed(2) : null,
    };
  });
  const endpoints = {};
  for (const [k, v] of Object.entries(data.metrics)) {
    const m = k.match(/^http_req_duration\{name:(.+)\}$/);
    if (m && v.values.max > 0) endpoints[m[1]] = { p95: +v.values['p(95)'].toFixed(1), avg: +v.values.avg.toFixed(1) };
  }
  const out = {
    module: MODULE, steps: rows, endpoints,
    checksPassRate: data.metrics.checks ? data.metrics.checks.values.rate : null,
    businessErrors: data.metrics.business_errors ? data.metrics.business_errors.values.count : 0,
    thresholdsFailed: Object.entries(data.metrics).filter(([, v]) => v.thresholds && Object.values(v.thresholds).some((t) => !t.ok)).map(([k]) => k),
  };
  let txt = `\nMODULE ${MODULE}\n  step        vus   reqs    rps     p50     p95     p99   err%\n`;
  for (const r of rows) {
    txt += `  ${r.step.padEnd(10)} ${String(r.vus).padStart(4)} ${String(r.requests).padStart(6)} ${String(r.rps).padStart(6)} ${String(r.p50).padStart(7)} ${String(r.p95).padStart(7)} ${String(r.p99).padStart(7)} ${String(r.errorRate).padStart(6)}\n`;
  }
  txt += `  checks ${(out.checksPassRate * 100).toFixed(2)}%  business errors ${out.businessErrors}  thresholds failed: ${out.thresholdsFailed.length ? out.thresholdsFailed.join(', ') : 'none'}\n`;
  return { stdout: txt, [OUT]: JSON.stringify(out, null, 2) };
}

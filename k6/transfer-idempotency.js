// 실험 ② 멱등성. 반복(iteration) 1회 = 클라이언트의 "이체 1건" 요청이고, 같은 멱등키로 여러 번 보낸다.
// 실행 후 DB 의 이체 건수 - logical_requests = 중복 이체 건수(실행 스크립트가 계산).
//
//   SCENARIO=sequential  같은 키를 RESEND 번 순차 전송(응답을 못 받았다고 보고 다시 보냄)
//   SCENARIO=concurrent  같은 키를 RESEND 번 동시 전송(더블클릭, 재시도 폭주)
//   SCENARIO=mismatch    같은 키로 금액만 바꿔 다시 전송(클라이언트 버그) → 409 가 나와야 한다
//   SCENARIO=timeout     클라이언트 타임아웃(TIMEOUT) → 상태 조회(원거래 조회) → 없으면 같은 키로 재전송
//
// 실행: k6 run -e SCENARIO=concurrent -e OUT=result.json k6/transfer-idempotency.js
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const SCENARIO = __ENV.SCENARIO || 'sequential';
const RESEND = parseInt(__ENV.RESEND || '3');
const HOT = parseInt(__ENV.HOT || '1000');
const AMOUNT = parseInt(__ENV.AMOUNT || '100');
const TIMEOUT = __ENV.TIMEOUT || '30ms';
const LOOKUP_DELAY = parseFloat(__ENV.LOOKUP_DELAY || '0.01');   // 타임아웃 후 원거래 조회까지 대기(초)
const MAX_LOOKUPS = 5;
const FIRST_ID = 2;
const CUSTOMER_ACCOUNTS = 2000;

const logical = new Counter('logical_requests');
const outcome = {
  TRANSFER_COMPLETED: new Counter('res_created'),
  TRANSFER_REPLAYED: new Counter('res_replayed'),
  IDEMPOTENCY_KEY_CONFLICT: new Counter('res_key_conflict'),
  INTERNAL_ERROR: new Counter('res_server_error'),
};
const other = new Counter('res_other');
const timeouts = new Counter('res_timeout');
const lookupFound = new Counter('lookup_found');
const lookupNotFound = new Counter('lookup_not_found');
const resends = new Counter('resends');

export const options = {
  vus: parseInt(__ENV.VUS || '20'),
  duration: __ENV.DURATION || '20s',
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

function pick(n) {
  return FIRST_ID + Math.floor(Math.random() * n);
}

function request(key, body, timeout) {
  const params = {
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
  };
  if (timeout) {
    params.timeout = timeout;
  }
  return ['POST', `${BASE_URL}/transfers`, JSON.stringify(body), params];
}

function record(res) {
  if (res.status === 0) {
    timeouts.add(1);   // 응답 없음(타임아웃). 서버에서는 처리됐을 수도 있다 = 결과 불명
    return;
  }
  let code = 'UNKNOWN';
  try {
    code = res.json('code');
  } catch (e) {
    // JSON 아님
  }
  (outcome[code] || other).add(1);
}

export default function () {
  const from = pick(HOT);
  let to;
  do {
    to = pick(CUSTOMER_ACCOUNTS);
  } while (to === from);
  const key = `${SCENARIO}-${__VU}-${__ITER}-${Date.now()}`;
  const body = { fromAccountId: from, toAccountId: to, amount: AMOUNT };
  logical.add(1);

  if (SCENARIO === 'sequential') {
    for (let i = 0; i < RESEND; i++) {
      record(http.request(...request(key, body)));
    }
  } else if (SCENARIO === 'concurrent') {
    const reqs = [];
    for (let i = 0; i < RESEND; i++) {
      reqs.push(request(key, body));
    }
    http.batch(reqs).forEach(record);
  } else if (SCENARIO === 'mismatch') {
    record(http.request(...request(key, body)));
    record(http.request(...request(key, { ...body, amount: AMOUNT + 1 })));
  } else if (SCENARIO === 'timeout') {
    let res = http.request(...request(key, body, TIMEOUT));
    record(res);
    for (let i = 0; i < MAX_LOOKUPS && res.status === 0; i++) {
      sleep(LOOKUP_DELAY);
      // 결과 불명 → 원거래 조회. 있으면 처리된 것이므로 재전송하지 않는다.
      const lookup = http.get(`${BASE_URL}/transfers/${key}`);
      if (lookup.status === 200) {
        lookupFound.add(1);
        return;
      }
      lookupNotFound.add(1);
      // 없음 = 아직 처리 중이거나 도달 실패. 같은 키로 재전송한다(멱등키가 이중 처리를 막아야 한다).
      resends.add(1);
      res = http.request(...request(key, body, i < MAX_LOOKUPS - 1 ? TIMEOUT : null));
      record(res);
    }
  }
}

export function handleSummary(data) {
  const m = data.metrics;
  const count = (name) => (m[name] ? m[name].values.count : 0);
  const summary = {
    scenario: SCENARIO,
    resend: RESEND,
    hot: HOT,
    vus: options.vus,
    duration: options.duration,
    logical_requests: count('logical_requests'),
    http_requests: count('http_reqs'),
    p95_ms: m.http_req_duration.values['p(95)'],
    created: count('res_created'),
    replayed: count('res_replayed'),
    key_conflict: count('res_key_conflict'),
    server_error: count('res_server_error'),
    other: count('res_other'),
    timeout: count('res_timeout'),
    lookup_found: count('lookup_found'),
    lookup_not_found: count('lookup_not_found'),
    resends: count('resends'),
  };
  const out = {};
  out[__ENV.OUT || 'summary.json'] = JSON.stringify(summary, null, 2);
  out.stdout = JSON.stringify(summary) + '\n';
  return out;
}

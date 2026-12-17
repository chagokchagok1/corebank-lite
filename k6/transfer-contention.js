// 실험 ① 동시 이체 부하. 경합 정도는 HOT(출금 계좌 풀 크기)로 조절한다.
//
//   HOT=1     모든 이체가 같은 계좌에서 출금 → 최대 경합
//   HOT=1000  출금 계좌 1,000개에 분산 → 낮은 경합
//   BIDIR=true 입금 계좌도 HOT 풀에서 고른다(A→B, B→A 동시 발생 → 데드락 재현용, HOT >= 2)
//
// 전제: scripts/seed.sql 데이터(고객 계좌 id 2..2001, 계좌당 1,000,000원).
// 실행: k6 run -e HOT=10 -e OUT=result.json k6/transfer-contention.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const HOT = parseInt(__ENV.HOT || '10');
const BIDIR = __ENV.BIDIR === 'true';
const AMOUNT = parseInt(__ENV.AMOUNT || '100');
const FIRST_ID = 2;
const CUSTOMER_ACCOUNTS = 2000;

// 응답 코드별 건수. 실패율은 "정합성을 지키는 비용"으로 기록한다.
const outcome = {
  TRANSFER_COMPLETED: new Counter('res_completed'),
  OPTIMISTIC_LOCK_FAILED: new Counter('res_optimistic_conflict'),
  LOCK_CONFLICT: new Counter('res_lock_conflict'),
  INSUFFICIENT_BALANCE: new Counter('res_insufficient'),
};
const other = new Counter('res_other');

export const options = {
  vus: parseInt(__ENV.VUS || '50'),
  duration: __ENV.DURATION || '20s',
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

function pick(n) {
  return FIRST_ID + Math.floor(Math.random() * n);
}

export default function () {
  const from = pick(HOT);
  let to;
  do {
    to = BIDIR ? pick(HOT) : pick(CUSTOMER_ACCOUNTS);
  } while (to === from);

  const res = http.post(
    `${BASE_URL}/transfers`,
    JSON.stringify({ fromAccountId: from, toAccountId: to, amount: AMOUNT }),
    {
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': `${__VU}-${__ITER}-${Date.now()}`,
      },
    },
  );

  let code = 'UNKNOWN';
  try {
    code = res.json('code');
  } catch (e) {
    // 응답 본문이 JSON 이 아님(연결 오류 등)
  }
  (outcome[code] || other).add(1);
  check(res, { 'not 5xx': (r) => r.status < 500 });
}

// 실행 스크립트가 읽을 요약만 JSON 으로 남긴다.
export function handleSummary(data) {
  const m = data.metrics;
  const count = (name) => (m[name] ? m[name].values.count : 0);
  const summary = {
    hot: HOT,
    bidir: BIDIR,
    vus: options.vus,
    duration: options.duration,
    requests: count('http_reqs'),
    rps: m.http_reqs.values.rate,
    p50_ms: m.http_req_duration.values.med,
    p95_ms: m.http_req_duration.values['p(95)'],
    p99_ms: m.http_req_duration.values['p(99)'],
    completed: count('res_completed'),
    optimistic_conflict: count('res_optimistic_conflict'),
    lock_conflict: count('res_lock_conflict'),
    insufficient: count('res_insufficient'),
    other: count('res_other'),
  };
  const out = {};
  out[__ENV.OUT || 'summary.json'] = JSON.stringify(summary, null, 2);
  out.stdout = JSON.stringify(summary) + '\n';
  return out;
}

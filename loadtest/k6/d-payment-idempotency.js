import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import {
  BASE_URL,
  USER_PASSWORD,
  authHeaders,
  classifyOk,
  login,
  payDuration,
  userEmail,
} from './lib.js';

const pay2xx = new Counter('pay_2xx');
const pay409 = new Counter('pay_409');
const pay5xx = new Counter('pay_5xx');

export const options = {
  scenarios: {
    warmup: {
      executor: 'shared-iterations',
      vus: 1,
      iterations: 3,
      exec: 'warmup',
      maxDuration: '15s',
    },
    pay: {
      executor: 'per-vu-iterations',
      vus: 20,
      iterations: 1,
      exec: 'paySameKey',
      startTime: '6s',
      maxDuration: '1m',
    },
  },
  thresholds: {
    pay_5xx: ['count==0'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const token = login(userEmail(1), USER_PASSWORD);
  return {
    token,
    reservationId: Number(__ENV.RESERVATION_ID),
    cardId: Number(__ENV.CARD_ID),
    idempotencyKey: __ENV.IDEMPOTENCY_KEY,
  };
}

export function warmup() {
  http.get(`${BASE_URL}/actuator/health`, { tags: { name: 'warmup_health' } });
}

export function paySameKey(data) {
  const res = http.post(
    `${BASE_URL}/api/v1/reservations/${data.reservationId}/payments`,
    JSON.stringify({ cardId: data.cardId }),
    {
      headers: authHeaders(data.token, { 'Idempotency-Key': data.idempotencyKey }),
      responseCallback: http.expectedStatuses(200, 201, 409),
      tags: { name: 'pay' },
    }
  );
  classifyOk(res, [200, 201]);
  payDuration.add(res.timings.duration);
  if (res.status === 200 || res.status === 201) pay2xx.add(1);
  if (res.status === 409) pay409.add(1);
  if (res.status >= 500) pay5xx.add(1);
  check(res, {
    'payment success or in-progress conflict': (r) => [200, 201, 409].includes(r.status),
    'no technical 500': (r) => r.status < 500,
  });
}

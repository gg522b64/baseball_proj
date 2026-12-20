import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import {
  BASE_URL,
  USER_PASSWORD,
  authHeaders,
  classifyHold,
  loadFixture,
  login,
  userEmail,
  vuIndex,
} from './lib.js';

const hold201 = new Counter('hold_201');
const hold409 = new Counter('hold_409');
const holdOther = new Counter('hold_other');
const hold5xx = new Counter('hold_5xx');

export const options = {
  scenarios: {
    warmup: {
      executor: 'shared-iterations',
      vus: 2,
      iterations: 6,
      exec: 'warmup',
      maxDuration: '20s',
    },
    distinct: {
      executor: 'per-vu-iterations',
      vus: 100,
      iterations: 1,
      exec: 'holdDistinct',
      startTime: '8s',
      maxDuration: '1m',
    },
  },
  thresholds: {
    hold_201: ['count==100'],
    hold_409: ['count==0'],
    hold_other: ['count==0'],
    hold_5xx: ['count==0'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const fixture = loadFixture();
  const tokens = [];
  for (let i = 1; i <= 100; i++) {
    tokens.push(login(userEmail(i), USER_PASSWORD));
  }
  return { ...fixture, tokens };
}

export function warmup(data) {
  http.get(`${BASE_URL}/api/v1/games/${data.gameId}/seats?sectionId=${data.sectionId}`, {
    tags: { name: 'warmup_section_seats' },
  });
}

export function holdDistinct(data) {
  const index = vuIndex();
  const token = data.tokens[index];
  const seatId = data.seatIds[index];
  const res = http.post(
    `${BASE_URL}/api/v1/games/${data.gameId}/seats/${seatId}/holds`,
    null,
    {
      headers: authHeaders(token),
      responseCallback: http.expectedStatuses(201, 409),
      tags: { name: 'hold' },
    }
  );
  const kind = classifyHold(res);
  if (res.status === 201) hold201.add(1);
  else if (res.status === 409) hold409.add(1);
  else holdOther.add(1);
  if (res.status >= 500) hold5xx.add(1);
  if (res.status !== 201 && res.status !== 409) {
    console.error(`unexpected hold status=${res.status} vuIndex=${index} seatId=${seatId} body=${res.body}`);
  }
  check(res, {
    'distinct hold succeeded': (r) => r.status === 201,
    'no technical 500': (r) => r.status < 500,
  });
}

import http from 'k6/http';
import { check } from 'k6';
import {
  BASE_URL,
  USER_PASSWORD,
  authHeaders,
  classifyHold,
  classifyOk,
  loadFixture,
  login,
  payDuration,
  userEmail,
  vuIndex,
} from './lib.js';

const userCount = Number(__ENV.PAY_USERS || 50);

export const options = {
  scenarios: {
    prepare: {
      executor: 'per-vu-iterations',
      vus: userCount,
      iterations: 1,
      maxDuration: '2m',
    },
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const fixture = loadFixture();
  const users = [];
  for (let i = 1; i <= userCount; i++) {
    const token = login(userEmail(i), USER_PASSWORD);
    const cards = http.get(`${BASE_URL}/api/v1/cards`, { headers: authHeaders(token) });
    users.push({ token, cardId: cards.json()[0].id });
  }
  return { ...fixture, users };
}

export default function (data) {
  const index = vuIndex();
  const user = data.users[index];
  const seatId = data.seatIds[index];
  const hold = http.post(
    `${BASE_URL}/api/v1/games/${data.gameId}/seats/${seatId}/holds`,
    null,
    {
      headers: authHeaders(user.token),
      responseCallback: http.expectedStatuses(201, 409),
      tags: { name: 'hold' },
    }
  );
  classifyHold(hold);
  check(hold, { 'hold 201': (r) => r.status === 201 });
  if (hold.status !== 201) {
    return;
  }
  const reservationId = hold.json('reservationId');
  const pay = http.post(
    `${BASE_URL}/api/v1/reservations/${reservationId}/payments`,
    JSON.stringify({ cardId: user.cardId }),
    {
      headers: authHeaders(user.token, { 'Idempotency-Key': `load-e-${reservationId}` }),
      responseCallback: http.expectedStatuses(200, 201),
      tags: { name: 'pay' },
    }
  );
  classifyOk(pay, [200, 201]);
  payDuration.add(pay.timings.duration);
  check(pay, { 'pay success': (r) => r.status === 200 || r.status === 201 });
}

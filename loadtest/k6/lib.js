import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';
import { Counter, Rate, Trend } from 'k6/metrics';

export const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
export const USER_PASSWORD = 'LoadUser123!';

export const businessConflict = new Counter('business_conflict');
export const technicalFailure = new Counter('technical_failure');
export const businessSuccess = new Counter('business_success');
export const technicalFailureRate = new Rate('technical_failure_rate');
export const businessConflictRate = new Rate('business_conflict_rate');
export const successDuration = new Trend('success_duration', true);
export const holdDuration = new Trend('hold_duration', true);
export const conflictDuration = new Trend('conflict_duration', true);
export const payDuration = new Trend('pay_duration', true);

export function vuIndex() {
  return exec.scenario.iterationInInstance;
}

export function userEmail(index) {
  return `load-user-${String(index).padStart(3, '0')}@example.com`;
}

export function login(email, password) {
  const res = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ email, password }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } }
  );
  check(res, { 'login 200': (r) => r.status === 200 });
  return res.json('accessToken');
}

export function authHeaders(token, extra) {
  return Object.assign(
    {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    extra || {}
  );
}

export function classifyHold(res) {
  holdDuration.add(res.timings.duration);
  if (res.status === 201) {
    businessSuccess.add(1);
    technicalFailureRate.add(false);
    businessConflictRate.add(false);
    successDuration.add(res.timings.duration);
    return 'success';
  }
  if (res.status === 409) {
    businessConflict.add(1);
    technicalFailureRate.add(false);
    businessConflictRate.add(true);
    conflictDuration.add(res.timings.duration);
    return 'conflict';
  }
  technicalFailure.add(1);
  technicalFailureRate.add(true);
  businessConflictRate.add(false);
  return 'technical';
}

export function classifyOk(res, okStatuses) {
  if (okStatuses.includes(res.status)) {
    businessSuccess.add(1);
    technicalFailureRate.add(false);
    successDuration.add(res.timings.duration);
    return 'success';
  }
  if (res.status >= 400 && res.status < 500) {
    businessConflict.add(1);
    technicalFailureRate.add(false);
    return 'conflict';
  }
  technicalFailure.add(1);
  technicalFailureRate.add(true);
  return 'technical';
}

export function loadFixture() {
  const gameId = Number(__ENV.GAME_ID);
  const sectionId = Number(__ENV.SECTION_ID);
  const seatIds = (__ENV.SEAT_IDS || '').split(',').filter(Boolean).map(Number);
  return { gameId, sectionId, seatIds };
}

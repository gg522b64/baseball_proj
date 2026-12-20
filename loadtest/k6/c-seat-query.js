import http from 'k6/http';
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { BASE_URL, classifyOk, loadFixture } from './lib.js';

const responseBytes = new Trend('response_bytes');
const sectionResponseBytes = new Trend('section_response_bytes');
const transferBytes = new Trend('transfer_bytes');
const sectionTransferBytes = new Trend('section_transfer_bytes');
const allSeatsDuration = new Trend('all_seats_duration', true);
const sectionSeatsDuration = new Trend('section_seats_duration', true);
const allSeatsWaiting = new Trend('all_seats_waiting', true);
const sectionSeatsWaiting = new Trend('section_seats_waiting', true);
const allSeatsReceiving = new Trend('all_seats_receiving', true);
const sectionSeatsReceiving = new Trend('section_seats_receiving', true);

const vus = Number(__ENV.QUERY_VUS || 10);
const duration = __ENV.QUERY_DURATION || '20s';

export const options = {
  scenarios: {
    warmup: {
      executor: 'constant-vus',
      vus: 2,
      duration: '8s',
      exec: 'warmup',
    },
    query: {
      executor: 'constant-vus',
      vus,
      duration,
      exec: 'querySeats',
      startTime: '8s',
    },
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  return loadFixture();
}

export function warmup(data) {
  http.get(`${BASE_URL}/api/v1/games/${data.gameId}/seats?sectionId=${data.sectionId}`, {
    tags: { name: 'warmup_section_seats' },
  });
}

export function querySeats(data) {
  const all = http.get(`${BASE_URL}/api/v1/games/${data.gameId}/seats`, {
    tags: { name: 'all_seats' },
  });
  classifyOk(all, [200]);
  responseBytes.add(all.body ? all.body.length : 0);
  transferBytes.add(Number(all.headers['Content-Length'] || (all.body ? all.body.length : 0)));
  allSeatsDuration.add(all.timings.duration);
  allSeatsWaiting.add(all.timings.waiting);
  allSeatsReceiving.add(all.timings.receiving);
  check(all, {
    'all seats 200': (r) => r.status === 200,
    'all seats 10000': (r) => {
      try {
        return r.json().length === 10000;
      } catch (e) {
        return false;
      }
    },
  });

  const section = http.get(`${BASE_URL}/api/v1/games/${data.gameId}/seats?sectionId=${data.sectionId}`, {
    tags: { name: 'section_seats' },
  });
  classifyOk(section, [200]);
  sectionResponseBytes.add(section.body ? section.body.length : 0);
  sectionTransferBytes.add(Number(section.headers['Content-Length'] || (section.body ? section.body.length : 0)));
  sectionSeatsDuration.add(section.timings.duration);
  sectionSeatsWaiting.add(section.timings.waiting);
  sectionSeatsReceiving.add(section.timings.receiving);
  check(section, {
    'section seats 200': (r) => r.status === 200,
    'section seats 1000': (r) => {
      try {
        return r.json().length === 1000;
      } catch (e) {
        return false;
      }
    },
  });
}

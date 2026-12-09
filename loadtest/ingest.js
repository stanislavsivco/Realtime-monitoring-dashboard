import http from 'k6/http';
import exec from 'k6/execution';
import { check, sleep } from 'k6';

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const AGENT_API_KEY = __ENV.AGENT_API_KEY || '';
const AGENT_COUNTS = (__ENV.AGENTS || '50,100,500').split(',').map((value) => parseInt(value.trim(), 10));
const INTERVAL_SECONDS = parseInt(__ENV.INTERVAL_SECONDS || '5', 10);
const RAMP_UP_SECONDS = parseInt(__ENV.RAMP_UP_SECONDS || '30', 10);
const HOLD_SECONDS = parseInt(__ENV.HOLD_SECONDS || '120', 10);
const RAMP_DOWN_SECONDS = 10;
const PAUSE_SECONDS = parseInt(__ENV.PAUSE_SECONDS || '30', 10);
const SEED = parseInt(__ENV.SEED || '1', 10);
const SPIKE_RATIO = parseFloat(__ENV.SPIKE_RATIO || '0.02');
const P95_MS = parseInt(__ENV.P95_MS || '500', 10);
const P99_MS = parseInt(__ENV.P99_MS || '1000', 10);
const MAX_ERROR_RATE = parseFloat(__ENV.MAX_ERROR_RATE || '0.01');
const REGISTER_BATCH_SIZE = 20;

if (AGENT_API_KEY === '') {
  throw new Error('AGENT_API_KEY is not set. Pass it with -e AGENT_API_KEY=...');
}
if (AGENT_COUNTS.length === 0 || AGENT_COUNTS.some((count) => !Number.isInteger(count) || count < 1)) {
  throw new Error('AGENTS must be a comma separated list of positive integers, for example 50,100,500');
}
if (!Number.isInteger(SEED) || SEED < 1 || SEED > 40000) {
  throw new Error('SEED must be an integer from 1 to 40000');
}

const POOL_SIZE = Math.max(...AGENT_COUNTS);
const AGENT_PREFIX = 'k6-s' + SEED;
const HEADERS = { 'Content-Type': 'application/json', 'X-Agent-Key': AGENT_API_KEY };

function buildScenarios() {
  const scenarios = {};
  const scenarioSeconds = RAMP_UP_SECONDS + HOLD_SECONDS + RAMP_DOWN_SECONDS;
  let startSeconds = 0;
  for (const count of AGENT_COUNTS) {
    scenarios['agents_' + count] = {
      executor: 'ramping-vus',
      startTime: startSeconds + 's',
      startVUs: 0,
      stages: [
        { duration: RAMP_UP_SECONDS + 's', target: count },
        { duration: HOLD_SECONDS + 's', target: count },
        { duration: RAMP_DOWN_SECONDS + 's', target: 0 },
      ],
      gracefulRampDown: RAMP_DOWN_SECONDS + 's',
      gracefulStop: '10s',
    };
    startSeconds += scenarioSeconds + PAUSE_SECONDS;
  }
  return scenarios;
}

function buildThresholds() {
  const thresholds = { checks: ['rate>0.99'] };
  for (const count of AGENT_COUNTS) {
    const tags = 'scenario:agents_' + count + ',endpoint:ingest';
    thresholds['http_req_duration{' + tags + '}'] = ['p(95)<' + P95_MS, 'p(99)<' + P99_MS];
    thresholds['http_req_failed{' + tags + '}'] = ['rate<' + MAX_ERROR_RATE];
  }
  return thresholds;
}

export const options = {
  setupTimeout: '5m',
  scenarios: buildScenarios(),
  thresholds: buildThresholds(),
};

function machineId(index) {
  const chunk = (SEED * 100000 + index).toString(16).padStart(8, '0');
  return chunk.repeat(8);
}

function hostname(index) {
  return AGENT_PREFIX + '-agent-' + String(index + 1).padStart(4, '0');
}

function between(min, max) {
  return Math.round((min + Math.random() * (max - min)) * 10) / 10;
}

function createMetric(deviceId) {
  const spike = Math.random() < SPIKE_RATIO;
  return {
    deviceId: deviceId,
    cpu: spike ? between(91, 99) : between(5, 60),
    ram: between(20, 70),
    disk: between(30, 60),
    latencyMs: Math.round(between(5, 80)),
    networkInMbps: between(0, 50),
    networkOutMbps: between(0, 20),
  };
}

export function setup() {
  const devices = [];
  for (let start = 0; start < POOL_SIZE; start += REGISTER_BATCH_SIZE) {
    const requests = [];
    const end = Math.min(start + REGISTER_BATCH_SIZE, POOL_SIZE);
    for (let index = start; index < end; index++) {
      const body = JSON.stringify({
        hostname: hostname(index),
        type: 'k6-agent',
        location: 'load-test',
        machineId: machineId(index),
      });
      requests.push(['POST', BASE_URL + '/api/devices/register', body, { headers: HEADERS, tags: { endpoint: 'register' } }]);
    }
    for (const response of http.batch(requests)) {
      if (response.status === 409) {
        throw new Error('The devices of SEED ' + SEED + ' already got their device tokens in an earlier run. '
          + 'Start with another SEED, for example -e SEED=' + (SEED + 1) + ', or reset the local database.');
      }
      if (response.status !== 200) {
        throw new Error('Registration failed with status ' + response.status + ': ' + response.body);
      }
      devices.push({ id: response.json('id'), token: response.json('deviceToken') });
    }
  }
  return { devices: devices };
}

function ingestHeaders(device) {
  if (device.token) {
    return { 'Content-Type': 'application/json', 'X-Device-Token': device.token };
  }
  return HEADERS;
}

export default function (data) {
  const device = data.devices[(exec.vu.idInTest - 1) % data.devices.length];

  if (exec.vu.iterationInScenario === 0) {
    sleep(Math.random() * INTERVAL_SECONDS);
  }

  const started = Date.now();
  const response = http.post(
    BASE_URL + '/api/devices/ingest',
    JSON.stringify(createMetric(device.id)),
    { headers: ingestHeaders(device), tags: { endpoint: 'ingest' } },
  );
  check(response, { 'ingest returns 201': (r) => r.status === 201 });

  const elapsedSeconds = (Date.now() - started) / 1000;
  sleep(Math.max(0, INTERVAL_SECONDS - elapsedSeconds));
}
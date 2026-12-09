# RMD metric ingest load test (k6)

Simulates agents that send metrics to the backend and measures the response time and the errors. Every simulated agent does what `agent/agent.py` does: it registers its device once with the `X-Agent-Key` header (`POST /api/devices/register`) and then sends one sample every 5 seconds with the device token it got (`POST /api/devices/ingest`, `X-Device-Token` header).

By default three scenarios run one after another in a single run: 50, 100 and 500 agents (10, 20 and 100 requests per second). Every scenario ramps up for 30 s, holds the full load for 2 minutes and ramps down for 10 s, followed by a 30 s pause. The whole run takes about 10 minutes.

## Requirements

- k6 (https://grafana.com/docs/k6/latest/set-up/install-k6/, on Windows for example `winget install k6`) or Docker
- The backend and the database running as for the e2e tests, with `SIMULATION_ENABLED=false` in `devops/.env` (the simulator would add its own metrics to the load)
- The value of `AGENT_API_KEY` from `devops/.env`

Run the test only against a local or a disposable stack. It creates up to 500 devices (`k6-s1-agent-0001` and so on) and thousands of metrics. Never point it at the Neon database or at Render.

## Running

From the project root, PowerShell with k6 installed:

```powershell
$env:AGENT_API_KEY = "..."
k6 run loadtest/ingest.js
```

With Docker (the backend is reached through `host.docker.internal`):

```powershell
docker run --rm -i -e AGENT_API_KEY=$env:AGENT_API_KEY -e BASE_URL=http://host.docker.internal:8080 -v "${PWD}/loadtest:/scripts" grafana/k6 run --summary-export=/scripts/summary.json /scripts/ingest.js
```

One scenario only, for a quick check:

```powershell
k6 run -e AGENTS=50 -e HOLD_SECONDS=30 loadtest/ingest.js
```

## Settings

| Variable | Meaning | Default |
| --- | --- | --- |
| `AGENT_API_KEY` | key sent in `X-Agent-Key` | required |
| `BASE_URL` | backend address | `http://localhost:8080` |
| `AGENTS` | numbers of agents, one scenario each | `50,100,500` |
| `INTERVAL_SECONDS` | time between two samples of one agent | `5` |
| `RAMP_UP_SECONDS` | time to start all agents of a scenario | `30` |
| `HOLD_SECONDS` | time with the full load | `120` |
| `PAUSE_SECONDS` | pause between scenarios | `30` |
| `SPIKE_RATIO` | share of samples with CPU above 90 %, they raise alerts | `0.02` |
| `SEED` | number that selects the set of devices (1 to 40000) | `1` |
| `P95_MS`, `P99_MS` | response time limits | `500`, `1000` |
| `MAX_ERROR_RATE` | share of failed requests, 0.01 is 1 % | `0.01` |

## Reading the result

Every scenario has its own lines in the summary, for example `http_req_duration{scenario:agents_500,endpoint:ingest}`:

- `http_req_duration` is the response time of an ingest request (avg, med, p(90), p(95), max). The limits are on p(95) and p(99).
- `http_req_failed` is the share of requests that did not return a success status. The limit is `MAX_ERROR_RATE`.
- `checks` counts the requests that returned exactly `201`.
- `http_reqs` shows the real request rate, it should match 10, 20 and 100 requests per second.

A line with a red cross means that the limit was exceeded and k6 ends with exit code 99. The limits are a starting point. Run the test once on your machine, look at the real numbers and then set `P95_MS` and `P99_MS` just above what a healthy backend reaches.

## Notes

- The agents share a fixed set of devices selected by `SEED`. A device name belongs to one machine ID.
- Registration gives every device its own device token and the simulated agents send their metrics with it (`X-Device-Token`), like `agent/agent.py` since version 1.2.0. A device gets its token only once, so a second run with the same `SEED` stops in the setup with status 409. Use a new `SEED` for every run (`-e SEED=2`, `-e SEED=3` and so on) or reset the local database. With a backend older than task 95 the registration returns no token and the test falls back to `X-Agent-Key`.
- If an admin deletes a `k6-` device in the application, its machine ID is blocked and the next run stops in the setup with status 403. Unblock the devices on the blocked devices endpoint or start with another `SEED`. For a local stack `docker compose -f docker-compose.yml -f docker-compose.local-db.yml down -v` removes everything.
- Run k6 on a different machine than the backend if you can. On one machine they compete for the CPU and the numbers are worse than the real ones.
- Login and registration have their own rate limit per IP address. The ingest endpoint has none, so the test measures the backend, not the limiter.
- `--summary-export` writes a JSON file next to the script. `loadtest/*.json` is ignored by Git.
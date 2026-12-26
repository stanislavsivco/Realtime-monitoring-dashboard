# Monitoring Agent

Collects real hardware metrics (CPU, RAM, disk, latency) and sends them to the backend.

## Setup
```bash
pip install -r requirements.txt
```

## Run
```bash
python agent.py
```

On first run, the agent registers itself with the backend using this machine's hostname and caches the assigned device ID in `.device_id`. Subsequent runs reuse this cached ID.

`AGENT_API_KEY` is only the registration key. The registration returns a device token that belongs to this one device, the agent saves it in `.device_token` (readable only by its owner on Linux and macOS) and sends it in the `X-Device-Token` header with every metric and with the details. The backend takes the device from the token, so an agent can only send data of its own device. Treat `.device_token` like a password and never copy it to another machine.

A device gets its token only once. When `.device_token` is lost (reinstall, deleted folder), the agent tries to register again and the backend answers 409, the agent then stops with an `[Already enrolled]` message. An admin resets the token (`POST /api/devices/{id}/reset-token`) and the next start of the agent gets a new one. When the backend rejects the token with 401 (for example after such a reset), the agent registers again on its own. With a backend that does not issue tokens yet, the agent keeps sending `X-Agent-Key` as before.

The backend recognizes a machine by its machine ID, not by its name. The agent reads the operating system's machine ID (MachineGuid on Windows, /etc/machine-id on Linux, IOPlatformUUID on macOS) with py-machineid and sends only an HMAC-SHA256 hash of it, never the raw ID. If the OS machine ID cannot be read, the agent hashes the random ID stored in `.machine_id` instead. Because of this, an admin can rename the device in the dashboard and the agent still finds it after a restart.

When an admin deletes an agent device, its machine ID is blocked. The agent gets 404 for its metrics, tries to register again, gets 403 and stops with a `[Blocked]` message. It stays blocked until an admin removes the block (`DELETE /api/devices/blocked/{id}`), after that start the agent again. The agent also stops on other permanent registration errors (400, 401), because retrying would never help. It keeps retrying every 5 seconds when the backend is unreachable, returns 5xx, 408 or 429.

Besides metrics, the agent sends device details to `PUT /api/devices/details`: OS name, release and version, architecture, CPU cores, total RAM, disks with their size, boot time, the main IP address and the agent and Python version. They are read the same way on Windows, Linux and macOS. The details are sent after start, every hour and after a re-registration. When sending fails, the agent tries again after 60 seconds and keeps sending metrics in the meantime. The IP address is the one of the network card the agent would use to reach the internet, no packet is sent to find it. CD drives, snap images and drives that cannot be read are skipped.

## Tests
```bash
cd agent
python -m unittest agentTests -v
```

The tests need no running backend, no network and no AGENT_API_KEY. They load agent.py with test settings, redirect .device_id and .machine_id to a temporary folder and mock requests, psutil, py-machineid and time.sleep, so your real cached device ID is never touched.

The pipeline runs these tests on Ubuntu, Windows and macOS. Because they mock py-machineid, it then runs `python check_machine_id.py`, which reads the real machine ID, prints OK or FAIL (never the ID itself) and fails the job on FAIL.

## Configuration
Set `BACKEND_BASE_URL` as an environment variable if the backend is not running on `localhost:8080`, e.g.:

```bash
export BACKEND_BASE_URL=http://192.168.1.50:8080/api/devices
python agent.py
```
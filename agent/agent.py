import hashlib
import hmac
import os
import time
import socket
import platform
import uuid
from datetime import datetime, timezone
import psutil
import requests

try:
    import machineid
except ImportError:
    machineid = None

BACKEND_BASE_URL = os.environ.get("BACKEND_BASE_URL", "http://localhost:8080/api/devices")
INTERVAL_SECONDS = int(os.environ.get("INTERVAL_SECONDS", "5"))
AGENT_API_KEY = os.environ.get("AGENT_API_KEY", "").strip()

if not AGENT_API_KEY:
    raise SystemExit("AGENT_API_KEY environment variable is not set. The agent cannot authenticate with the backend.")

AGENT_DIR = os.path.dirname(os.path.abspath(__file__))
DEVICE_ID_FILE = os.path.join(AGENT_DIR, ".device_id")
DEVICE_TOKEN_FILE = os.path.join(AGENT_DIR, ".device_token")
MACHINE_ID_FILE = os.path.join(AGENT_DIR, ".machine_id")
MACHINE_ID_APP = "realtime-monitoring-dashboard"
RETRYABLE_CLIENT_ERRORS = (408, 429)
AGENT_VERSION = "1.2.0"
DETAILS_INTERVAL_SECONDS = 3600
DETAILS_RETRY_SECONDS = 60
MAX_DISKS = 64
SKIPPED_FILESYSTEMS = ("squashfs",)

_last_net_io = None
_last_net_time = None


def get_hostname():
    return socket.gethostname()


def get_machine_id():
    if os.path.exists(MACHINE_ID_FILE):
        with open(MACHINE_ID_FILE, "r") as f:
            return f.read().strip()

    machine_id = str(uuid.uuid4())
    with open(MACHINE_ID_FILE, "w") as f:
        f.write(machine_id)
    return machine_id


def get_machine_hash():
    try:
        if machineid is None:
            raise RuntimeError("py-machineid is not installed")
        return machineid.hashed_id(MACHINE_ID_APP)
    except Exception as e:
        print(f"[Machine ID] OS machine ID is not available ({e}). Using {MACHINE_ID_FILE} instead.")
        return hmac.new(get_machine_id().encode(), MACHINE_ID_APP.encode(), hashlib.sha256).hexdigest()


def register_device():
    device_name = f"{get_hostname()}-{get_machine_id()[:8]}"

    payload = {
        "hostname": device_name,
        "type": platform.system(),
        "location": "Unknown",
        "machineId": get_machine_hash()
    }

    response = requests.post(
        f"{BACKEND_BASE_URL}/register",
        json=payload,
        headers=agent_headers(),
        timeout=10
    )

    response.raise_for_status()

    device = response.json()
    device_id = device["id"]
    device_token = device.get("deviceToken")

    with open(DEVICE_ID_FILE, "w") as f:
        f.write(str(device_id))

    if device_token:
        save_device_token(device_token)
        print(f"[Registered] Device name '{device_name}' -> Device ID {device_id} with its own device token")
    else:
        forget_device_token()
        print(f"[Registered] Device name '{device_name}' -> Device ID {device_id}")
    return device_id


def agent_headers(device_token=None):
    if device_token:
        return {"Content-Type": "application/json", "X-Device-Token": device_token}
    return {"Content-Type": "application/json", "X-Agent-Key": AGENT_API_KEY}


def save_device_token(device_token):
    descriptor = os.open(DEVICE_TOKEN_FILE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(descriptor, "w", encoding="ascii") as f:
        f.write(device_token)


def read_cached_device_token():
    if not os.path.exists(DEVICE_TOKEN_FILE):
        return None
    try:
        with open(DEVICE_TOKEN_FILE, "r", encoding="ascii") as f:
            return f.read().strip() or None
    except (OSError, UnicodeDecodeError):
        return None


def forget_device_token():
    if os.path.exists(DEVICE_TOKEN_FILE):
        os.remove(DEVICE_TOKEN_FILE)


def read_cached_device_id():
    if not os.path.exists(DEVICE_ID_FILE):
        return None

    try:
        with open(DEVICE_ID_FILE, "r") as f:
            device_id = int(f.read().strip())
    except ValueError:
        print(f"[Invalid Cache] {DEVICE_ID_FILE} does not contain a number. Registering again...")
        return None

    if device_id <= 0:
        print(f"[Invalid Cache] Device ID {device_id} is not a positive number. Registering again...")
        return None

    return device_id


def load_or_register_device_id():
    device_id = read_cached_device_id()
    if device_id is not None and read_cached_device_token() is not None:
        print(f"[Cached] Using existing Device ID {device_id}")
        return device_id

    if device_id is not None:
        print(f"[No Token] Device ID {device_id} has no device token yet. Registering to get one...")

    while True:
        try:
            return register_device()
        except requests.exceptions.HTTPError as e:
            status = e.response.status_code if e.response is not None else None
            if status == 403:
                raise SystemExit("[Blocked] An administrator deleted this device. "
                                 "Ask an admin to unblock it, then start the agent again.")
            if status == 409:
                raise SystemExit("[Already enrolled] Backend returned 409: this device already has a device token "
                                 "and this agent does not have it. Ask an admin to reset the token of this device, "
                                 "then start the agent again.")
            if status is not None and 400 <= status < 500 and status not in RETRYABLE_CLIENT_ERRORS:
                raise SystemExit(f"[Registration rejected] Backend returned {status}: {e.response.text}")
            print(f"[Registration failed] {e}. Retrying in 5s...")
            time.sleep(5)
        except requests.exceptions.RequestException as e:
            print(f"[Registration failed] {e}. Retrying in 5s...")
            time.sleep(5)


def get_latency(host="1.1.1.1", port=443):
    try:
        start_time = time.perf_counter()
        with socket.create_connection((host, port), timeout=2):
            return round((time.perf_counter() - start_time) * 1000, 2)
    except OSError:
        return None


def get_network_mbps():
    global _last_net_io, _last_net_time

    current = psutil.net_io_counters()
    current_time = time.time()

    if _last_net_io is None:
        _last_net_io = current
        _last_net_time = current_time
        return None, None

    elapsed = current_time - _last_net_time
    if elapsed <= 0:
        return None, None

    bytes_in_per_sec = (current.bytes_recv - _last_net_io.bytes_recv) / elapsed
    bytes_out_per_sec = (current.bytes_sent - _last_net_io.bytes_sent) / elapsed

    _last_net_io = current
    _last_net_time = current_time

    mbps_in = round(max(bytes_in_per_sec, 0) * 8 / 1_000_000, 3)
    mbps_out = round(max(bytes_out_per_sec, 0) * 8 / 1_000_000, 3)
    return mbps_in, mbps_out


def collect_metrics(device_id):
    network_in, network_out = get_network_mbps()
    return {
        "deviceId": device_id,
        "cpu": psutil.cpu_percent(interval=1),
        "ram": psutil.virtual_memory().percent,
        "disk": psutil.disk_usage('/').percent,
        "latencyMs": get_latency(),
        "networkInMbps": network_in,
        "networkOutMbps": network_out
    }


def limit_text(value, max_length):
    if not value:
        return None
    return value.strip()[:max_length] or None


def get_ip_address():
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as udp:
            udp.connect(("1.1.1.1", 80))
            return udp.getsockname()[0]
    except OSError:
        return None


def get_disks():
    disks = []
    seen = set()
    for partition in psutil.disk_partitions(all=False):
        mountpoint = partition.mountpoint
        if (mountpoint in seen or len(mountpoint) > 255 or "cdrom" in partition.opts
                or partition.fstype in SKIPPED_FILESYSTEMS):
            continue
        try:
            total = psutil.disk_usage(mountpoint).total
        except OSError:
            continue
        seen.add(mountpoint)
        disks.append({"mountpoint": mountpoint, "totalBytes": total})
    return disks[:MAX_DISKS]


def collect_details(device_id):
    boot_time = datetime.fromtimestamp(psutil.boot_time(), timezone.utc)
    return {
        "deviceId": device_id,
        "osName": limit_text(platform.system(), 100) or "Unknown",
        "osRelease": limit_text(platform.release(), 100),
        "osVersion": limit_text(platform.version(), 255),
        "architecture": limit_text(platform.machine(), 50),
        "cpuLogicalCores": psutil.cpu_count() or 1,
        "cpuPhysicalCores": psutil.cpu_count(logical=False),
        "ramTotalBytes": psutil.virtual_memory().total,
        "disks": get_disks(),
        "bootTime": boot_time.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "ipAddress": get_ip_address(),
        "agentVersion": AGENT_VERSION,
        "pythonVersion": platform.python_version()
    }


def send_details(device_id, device_token=None):
    try:
        payload = collect_details(device_id)
        response = requests.put(
            f"{BACKEND_BASE_URL}/details",
            json=payload,
            headers=agent_headers(device_token),
            timeout=10
        )
    except Exception as e:
        print(f"[Details failed] {e}")
        return False

    if response.status_code in (200, 204):
        print(f"[Details] {payload['osName']} {payload['osRelease'] or ''} | "
              f"{payload['cpuLogicalCores']} cores | {len(payload['disks'])} disks")
        return True

    print(f"[Details rejected {response.status_code}] {response.text}")
    return False


def main():
    print("Hardware Agent starting...")
    device_id = load_or_register_device_id()
    device_token = read_cached_device_token()

    ingest_url = f"{BACKEND_BASE_URL}/ingest"
    print(f"Sending metrics for Device ID {device_id} to: {ingest_url} every {INTERVAL_SECONDS}s\n")

    next_details_at = 0.0

    while True:
        if time.monotonic() >= next_details_at:
            sent = send_details(device_id, device_token)
            next_details_at = time.monotonic() + (DETAILS_INTERVAL_SECONDS if sent else DETAILS_RETRY_SECONDS)

        try:
            payload = collect_metrics(device_id)
            response = requests.post(
                ingest_url,
                json=payload,
                headers=agent_headers(device_token),
                timeout=5
            )

            if response.status_code in (200, 201):
                net_in = payload['networkInMbps']
                net_out = payload['networkOutMbps']
                net_str = f"NetIn: {net_in} Mbps | NetOut: {net_out} Mbps" if net_in is not None else "NetIn: -- | NetOut: --"
                print(f"[OK] CPU: {payload['cpu']}% | RAM: {payload['ram']}% | "
                      f"DISK: {payload['disk']}% | Latency: {payload['latencyMs']}ms | {net_str}")
            elif response.status_code == 404:
                print(f"[Not Found] Device ID {device_id} no longer exists on the backend. Registering again...")
                if os.path.exists(DEVICE_ID_FILE):
                    os.remove(DEVICE_ID_FILE)
                forget_device_token()
                device_id = load_or_register_device_id()
                device_token = read_cached_device_token()
                next_details_at = 0.0
            elif response.status_code == 401 and device_token:
                print(f"[Token Rejected] The backend no longer accepts the device token of Device ID {device_id}. "
                      f"Registering again...")
                forget_device_token()
                device_id = load_or_register_device_id()
                device_token = read_cached_device_token()
                next_details_at = 0.0
            else:
                print(f"[Error {response.status_code}] Backend rejected metrics: {response.text}")

        except requests.exceptions.ConnectionError:
            print("[Connection Error] Spring Boot backend is offline or unreachable.")
        except Exception as e:
            print(f"[Unexpected Error]: {e}")

        time.sleep(INTERVAL_SECONDS)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nAgent stopped.")
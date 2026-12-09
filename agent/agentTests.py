import contextlib
import importlib.util
import io
import os
import shutil
import tempfile
import types
import unittest
from unittest import mock

import requests

AGENT_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "agent.py")
KEY = "test-agent-key-0123456789abcdef0123456789"
BASE = "http://backend.test/api/devices"
REGISTER, INGEST = f"{BASE}/register", f"{BASE}/ingest"
MACHINE_HASH = "0123456789abcdef" * 4
TOKEN = "device-token-5"
METRICS = {"cpu": 12.5, "ram": 40.0, "disk": 55.0, "latencyMs": 20.0, "networkInMbps": 1.0, "networkOutMbps": 2.0}


class StopLoop(BaseException):
    pass


class Resp:
    def __init__(self, status=200, body=None):
        self.status_code, self.text, self._body = status, "body", body

    def json(self):
        return self._body

    def raise_for_status(self):
        if self.status_code >= 400:
            raise requests.exceptions.HTTPError(str(self.status_code), response=self)


class Backend:
    def __init__(self, ingest=(), register=()):
        self.queues = {INGEST: list(ingest), REGISTER: list(register)}
        self.calls = []

    def post(self, url, **kwargs):
        self.calls.append((url, kwargs))
        result = self.queues[url].pop(0)
        if isinstance(result, BaseException):
            raise result
        return result

    def sent(self, url):
        return [kwargs for u, kwargs in self.calls if u == url]

    def ids(self):
        return [kwargs["json"]["deviceId"] for kwargs in self.sent(INGEST)]


def load_agent(env=None, remove=()):
    values = {"AGENT_API_KEY": KEY, "BACKEND_BASE_URL": BASE, "INTERVAL_SECONDS": "5", **(env or {})}
    with mock.patch.dict(os.environ, values):
        for name in remove:
            os.environ.pop(name, None)
        spec = importlib.util.spec_from_file_location("agent_under_test", AGENT_PATH)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
    return module


class AgentTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.agent = load_agent()
        self.agent.DEVICE_ID_FILE = os.path.join(self.tmp, ".device_id")
        self.agent.DEVICE_TOKEN_FILE = os.path.join(self.tmp, ".device_token")
        self.agent.MACHINE_ID_FILE = os.path.join(self.tmp, ".machine_id")
        self.agent.machineid = types.SimpleNamespace(hashed_id=mock.Mock(return_value=MACHINE_HASH))

    def write_id(self, content):
        with open(self.agent.DEVICE_ID_FILE, "wb" if isinstance(content, bytes) else "w") as f:
            f.write(content)

    def read_id(self):
        with open(self.agent.DEVICE_ID_FILE) as f:
            return f.read()

    def write_token(self, content):
        with open(self.agent.DEVICE_TOKEN_FILE, "w") as f:
            f.write(content)

    def read_token(self):
        with open(self.agent.DEVICE_TOKEN_FILE) as f:
            return f.read()

    def cache(self, device_id, token=TOKEN):
        self.write_id(device_id)
        self.write_token(token)

    def run_loop(self, backend, sleeps, collect=None, details=None):
        collect = collect or (lambda device_id: {"deviceId": device_id, **METRICS})
        self.details = details or mock.Mock(return_value=True)
        clock = {"now": 1000.0}
        effects = [None] * (sleeps - 1) + [StopLoop()]

        def fake_sleep(seconds):
            clock["now"] += seconds
            effect = effects.pop(0)
            if effect is not None:
                raise effect

        out = io.StringIO()
        with contextlib.redirect_stdout(out), \
                mock.patch.object(self.agent.requests, "post", side_effect=backend.post), \
                mock.patch.object(self.agent.time, "sleep", side_effect=fake_sleep) as sleep, \
                mock.patch.object(self.agent.time, "monotonic", side_effect=lambda: clock["now"]), \
                mock.patch.object(self.agent, "send_details", self.details), \
                mock.patch.object(self.agent, "collect_metrics", side_effect=collect):
            with self.assertRaises(StopLoop):
                self.agent.main()
        return out.getvalue(), sleep


class ConfigTest(unittest.TestCase):
    def test_missing_or_blank_api_key_exits(self):
        with self.assertRaises(SystemExit):
            load_agent(remove=("AGENT_API_KEY",))
        for value in ("", "   "):
            with self.assertRaises(SystemExit):
                load_agent(env={"AGENT_API_KEY": value})

    def test_defaults_and_trimmed_key(self):
        module = load_agent(env={"AGENT_API_KEY": f" {KEY}\n"}, remove=("BACKEND_BASE_URL", "INTERVAL_SECONDS"))
        self.assertEqual(module.AGENT_API_KEY, KEY)
        self.assertEqual(module.BACKEND_BASE_URL, "http://localhost:8080/api/devices")
        self.assertEqual(module.INTERVAL_SECONDS, 5)


class RegistrationTest(AgentTestCase):
    def register(self, backend):
        with contextlib.redirect_stdout(io.StringIO()), \
                mock.patch.object(self.agent.requests, "post", side_effect=backend.post), \
                mock.patch.object(self.agent, "get_hostname", return_value="lab-pc"):
            return self.agent.register_device()

    def test_sends_payload_and_key_then_saves_id(self):
        with open(self.agent.MACHINE_ID_FILE, "w") as f:
            f.write("abcdef12-3456")
        backend = Backend(register=[Resp(200, {"id": 17})])

        self.assertEqual(self.register(backend), 17)

        call = backend.sent(REGISTER)[0]
        self.assertEqual(call["json"]["hostname"], "lab-pc-abcdef12")
        self.assertEqual(call["json"]["machineId"], MACHINE_HASH)
        self.assertEqual(call["headers"]["X-Agent-Key"], KEY)
        self.assertEqual(call["timeout"], 10)
        self.assertEqual(self.read_id(), "17")

    def test_device_token_from_the_backend_is_saved(self):
        self.assertEqual(self.register(Backend(register=[Resp(200, {"id": 17, "deviceToken": "token-17"})])), 17)
        self.assertEqual(self.read_token(), "token-17")
        if os.name == "posix":
            self.assertEqual(os.stat(self.agent.DEVICE_TOKEN_FILE).st_mode & 0o777, 0o600)

    def test_backend_without_tokens_leaves_no_stale_token(self):
        self.write_token("old-token")
        self.register(Backend(register=[Resp(200, {"id": 17})]))
        self.assertFalse(os.path.exists(self.agent.DEVICE_TOKEN_FILE))

    def test_http_error_saves_nothing(self):
        with self.assertRaises(requests.exceptions.HTTPError):
            self.register(Backend(register=[Resp(401)]))
        self.assertFalse(os.path.exists(self.agent.DEVICE_ID_FILE))

    def test_machine_id_is_created_once_and_reused(self):
        first = self.agent.get_machine_id()
        self.assertEqual(first, self.agent.get_machine_id())


class MachineHashTest(AgentTestCase):
    def machine_hash(self):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            return self.agent.get_machine_hash(), out.getvalue()

    def test_uses_hashed_os_machine_id_with_app_name(self):
        self.assertEqual(self.machine_hash()[0], MACHINE_HASH)
        self.agent.machineid.hashed_id.assert_called_once_with("realtime-monitoring-dashboard")
        self.assertFalse(os.path.exists(self.agent.MACHINE_ID_FILE))

    def test_falls_back_to_hashed_local_id_when_os_id_is_unavailable(self):
        failing = types.SimpleNamespace(hashed_id=mock.Mock(side_effect=RuntimeError("no machine id")))
        for library in (None, failing):
            with self.subTest(library=library):
                self.agent.machineid = library
                first, out = self.machine_hash()
                second, _ = self.machine_hash()

                self.assertRegex(first, r"^[0-9a-f]{64}$")
                self.assertEqual(first, second)
                self.assertIn("[Machine ID]", out)


class DeviceIdCacheTest(AgentTestCase):
    def load(self, backend):
        with contextlib.redirect_stdout(io.StringIO()), \
                mock.patch.object(self.agent.requests, "post", side_effect=backend.post), \
                mock.patch.object(self.agent.time, "sleep") as sleep:
            return self.agent.load_or_register_device_id(), sleep

    def test_valid_cached_id_is_used_without_backend(self):
        for content in ("5", "5\n", "  5  "):
            self.cache(content)
            backend = Backend()
            self.assertEqual(self.load(backend)[0], 5)
            self.assertEqual(backend.calls, [])

    def test_corrupted_file_registers_again_instead_of_crashing(self):
        for content in ("abc", "", "  \n", "12abc", "1.5", "NaN", "0", "-1", b"\xff\xfe\x80"):
            with self.subTest(content=content):
                self.write_id(content)
                backend = Backend(register=[Resp(200, {"id": 42})])
                self.assertEqual(self.load(backend)[0], 42)
                self.assertEqual(self.read_id(), "42")

    def test_registration_is_retried_every_5s_while_backend_is_down(self):
        backend = Backend(register=[requests.exceptions.ConnectionError(), Resp(503), Resp(200, {"id": 8})])
        device_id, sleep = self.load(backend)
        self.assertEqual(device_id, 8)
        self.assertEqual(sleep.call_args_list, [mock.call(5), mock.call(5)])

    def test_temporary_client_errors_are_retried(self):
        backend = Backend(register=[Resp(408), Resp(429), Resp(200, {"id": 8})])
        device_id, sleep = self.load(backend)
        self.assertEqual(device_id, 8)
        self.assertEqual(sleep.call_count, 2)

    def test_blocked_device_stops_the_agent_without_retrying(self):
        backend = Backend(register=[Resp(403)])
        with self.assertRaises(SystemExit) as stopped:
            self.load(backend)
        self.assertIn("[Blocked]", str(stopped.exception.code))
        self.assertEqual(len(backend.sent(REGISTER)), 1)
        self.assertFalse(os.path.exists(self.agent.DEVICE_ID_FILE))

    def test_cached_id_without_token_registers_to_get_one(self):
        for token_file in (None, "", "  \n", b"\xff\xfe"):
            with self.subTest(token_file=token_file):
                self.write_id("5")
                if token_file is None:
                    self.agent.forget_device_token()
                else:
                    with open(self.agent.DEVICE_TOKEN_FILE, "wb" if isinstance(token_file, bytes) else "w") as f:
                        f.write(token_file)
                backend = Backend(register=[Resp(200, {"id": 5, "deviceToken": "token-5"})])
                self.assertEqual(self.load(backend)[0], 5)
                self.assertEqual(len(backend.sent(REGISTER)), 1)
                self.assertEqual(self.read_token(), "token-5")

    def test_already_enrolled_device_stops_with_a_clear_message(self):
        backend = Backend(register=[Resp(409)])
        with self.assertRaises(SystemExit) as stopped:
            self.load(backend)
        self.assertIn("[Already enrolled]", str(stopped.exception.code))
        self.assertIn("409", str(stopped.exception.code))
        self.assertEqual(len(backend.sent(REGISTER)), 1)

    def test_permanent_client_errors_stop_the_agent_without_retrying(self):
        for status in (400, 401, 409):
            with self.subTest(status=status):
                backend = Backend(register=[Resp(status)])
                with self.assertRaises(SystemExit) as stopped:
                    self.load(backend)
                self.assertIn(str(status), str(stopped.exception.code))
                self.assertEqual(len(backend.sent(REGISTER)), 1)


class MetricsTest(AgentTestCase):
    def test_latency_is_milliseconds_of_the_tcp_connect(self):
        clock = types.SimpleNamespace(perf_counter=mock.Mock(side_effect=[100.0, 100.01234]))
        network = types.SimpleNamespace(create_connection=mock.MagicMock())
        with mock.patch.object(self.agent, "time", clock), mock.patch.object(self.agent, "socket", network):
            self.assertEqual(self.agent.get_latency(), 12.34)
        network.create_connection.assert_called_once_with(("1.1.1.1", 443), timeout=2)

    def test_latency_is_none_when_the_connection_fails(self):
        for error in (TimeoutError(), ConnectionRefusedError(), OSError("unreachable")):
            with self.subTest(error=type(error).__name__):
                network = types.SimpleNamespace(create_connection=mock.Mock(side_effect=error))
                with mock.patch.object(self.agent, "socket", network):
                    self.assertIsNone(self.agent.get_latency())

    def test_network_rate(self):
        def counters(received, sent):
            return types.SimpleNamespace(bytes_recv=received, bytes_sent=sent)

        def run(samples, times):
            self.agent._last_net_io = None
            clock = types.SimpleNamespace(time=mock.Mock(side_effect=times))
            with mock.patch.object(self.agent.psutil, "net_io_counters", side_effect=samples), \
                    mock.patch.object(self.agent, "time", clock):
                return [self.agent.get_network_mbps() for _ in samples]

        self.assertEqual(run([counters(0, 0), counters(1_250_000, 625_000)], [1.0, 2.0]), [(None, None), (10.0, 5.0)])
        self.assertEqual(run([counters(0, 0), counters(9, 9)], [1.0, 1.0])[1], (None, None))
        self.assertEqual(run([counters(5_000_000, 5_000_000), counters(1, 1)], [1.0, 2.0])[1], (0.0, 0.0))

    def test_payload_matches_ingest_contract(self):
        with mock.patch.object(self.agent.psutil, "cpu_percent", return_value=33.3), \
                mock.patch.object(self.agent.psutil, "virtual_memory", return_value=types.SimpleNamespace(percent=44.4)), \
                mock.patch.object(self.agent.psutil, "disk_usage", return_value=types.SimpleNamespace(percent=55.5)), \
                mock.patch.object(self.agent, "get_latency", return_value=None), \
                mock.patch.object(self.agent, "get_network_mbps", return_value=(1.5, 2.5)):
            payload = self.agent.collect_metrics(9)
        self.assertEqual(payload, {"deviceId": 9, "cpu": 33.3, "ram": 44.4, "disk": 55.5,
                                   "latencyMs": None, "networkInMbps": 1.5, "networkOutMbps": 2.5})


def partition(mountpoint, fstype="ext4", opts="rw"):
    return types.SimpleNamespace(mountpoint=mountpoint, fstype=fstype, opts=opts)


class DetailsTest(AgentTestCase):
    def collect(self, **overrides):
        values = {"system": "Linux", "release": "6.8.0", "version": "#1 SMP", "machine": "x86_64",
                  "logical": 8, "physical": 4, **overrides}
        with mock.patch.object(self.agent.platform, "system", return_value=values["system"]), \
                mock.patch.object(self.agent.platform, "release", return_value=values["release"]), \
                mock.patch.object(self.agent.platform, "version", return_value=values["version"]), \
                mock.patch.object(self.agent.platform, "machine", return_value=values["machine"]), \
                mock.patch.object(self.agent.platform, "python_version", return_value="3.12.3"), \
                mock.patch.object(self.agent.psutil, "cpu_count",
                                  side_effect=lambda logical=True: values["logical"] if logical else values["physical"]), \
                mock.patch.object(self.agent.psutil, "virtual_memory", return_value=types.SimpleNamespace(total=8_589_934_592)), \
                mock.patch.object(self.agent.psutil, "boot_time", return_value=1_764_576_000.75), \
                mock.patch.object(self.agent, "get_disks", return_value=[{"mountpoint": "/", "totalBytes": 100}]), \
                mock.patch.object(self.agent, "get_ip_address", return_value="10.0.0.5"):
            return self.agent.collect_details(7)

    def test_payload_matches_details_contract(self):
        self.assertEqual(self.collect(), {
            "deviceId": 7, "osName": "Linux", "osRelease": "6.8.0", "osVersion": "#1 SMP",
            "architecture": "x86_64", "cpuLogicalCores": 8, "cpuPhysicalCores": 4,
            "ramTotalBytes": 8_589_934_592, "disks": [{"mountpoint": "/", "totalBytes": 100}],
            "bootTime": "2025-12-01T08:00:00Z", "ipAddress": "10.0.0.5",
            "agentVersion": self.agent.AGENT_VERSION, "pythonVersion": "3.12.3"})

    def test_missing_platform_values_become_none_and_long_values_are_cut(self):
        payload = self.collect(system="", release="", machine="", version="v" * 300, physical=None)
        self.assertEqual(payload["osName"], "Unknown")
        self.assertIsNone(payload["osRelease"])
        self.assertIsNone(payload["architecture"])
        self.assertIsNone(payload["cpuPhysicalCores"])
        self.assertEqual(len(payload["osVersion"]), 255)

    def test_unknown_logical_core_count_falls_back_to_one(self):
        self.assertEqual(self.collect(logical=None)["cpuLogicalCores"], 1)

    def test_disks_skip_unreadable_cdrom_snap_duplicate_and_too_long_mountpoints(self):
        partitions = [partition("C:\\", "NTFS"), partition("D:\\", "", "cdrom"), partition("/snap/core/1", "squashfs"),
                      partition("C:\\", "NTFS"), partition("E:\\", "NTFS"), partition("/" + "x" * 255)]

        def usage(mountpoint):
            if mountpoint == "E:\\":
                raise PermissionError("device not ready")
            return types.SimpleNamespace(total=500)

        with mock.patch.object(self.agent.psutil, "disk_partitions", return_value=partitions), \
                mock.patch.object(self.agent.psutil, "disk_usage", side_effect=usage):
            self.assertEqual(self.agent.get_disks(), [{"mountpoint": "C:\\", "totalBytes": 500}])

    def test_disks_are_limited_to_64(self):
        partitions = [partition(f"/mnt/{i}") for i in range(70)]
        with mock.patch.object(self.agent.psutil, "disk_partitions", return_value=partitions), \
                mock.patch.object(self.agent.psutil, "disk_usage", return_value=types.SimpleNamespace(total=1)):
            self.assertEqual(len(self.agent.get_disks()), 64)

    def test_ip_address_comes_from_the_outgoing_udp_socket(self):
        udp = mock.MagicMock()
        udp.__enter__.return_value.getsockname.return_value = ("192.168.1.20", 50000)
        network = types.SimpleNamespace(socket=mock.Mock(return_value=udp), AF_INET=2, SOCK_DGRAM=2)
        with mock.patch.object(self.agent, "socket", network):
            self.assertEqual(self.agent.get_ip_address(), "192.168.1.20")
        udp.__enter__.return_value.connect.assert_called_once_with(("1.1.1.1", 80))

    def test_ip_address_is_none_without_network(self):
        network = types.SimpleNamespace(socket=mock.Mock(side_effect=OSError("no network")), AF_INET=2, SOCK_DGRAM=2)
        with mock.patch.object(self.agent, "socket", network):
            self.assertIsNone(self.agent.get_ip_address())

    token = TOKEN

    def send(self, put):
        payload = {"deviceId": 7, "osName": "Linux", "osRelease": "6.8.0", "cpuLogicalCores": 8, "disks": []}
        out = io.StringIO()
        with contextlib.redirect_stdout(out), \
                mock.patch.object(self.agent, "collect_details", return_value=payload), \
                mock.patch.object(self.agent.requests, "put", put):
            return self.agent.send_details(7, self.token), out.getvalue()

    def test_send_details_puts_payload_with_key_and_timeout(self):
        put = mock.Mock(return_value=Resp(204))
        sent, out = self.send(put)
        self.assertTrue(sent)
        put.assert_called_once()
        self.assertEqual(put.call_args.args[0], f"{BASE}/details")
        self.assertEqual(put.call_args.kwargs["json"]["deviceId"], 7)
        self.assertEqual(put.call_args.kwargs["headers"]["X-Device-Token"], TOKEN)
        self.assertNotIn("X-Agent-Key", put.call_args.kwargs["headers"])
        self.assertEqual(put.call_args.kwargs["timeout"], 10)
        self.assertIn("[Details]", out)

    def test_send_details_without_token_uses_the_shared_key(self):
        self.token = None
        put = mock.Mock(return_value=Resp(204))
        self.send(put)
        self.assertEqual(put.call_args.kwargs["headers"]["X-Agent-Key"], KEY)

    def test_send_details_reports_rejection_without_raising(self):
        for status in (400, 401, 404, 500):
            with self.subTest(status=status):
                sent, out = self.send(mock.Mock(return_value=Resp(status)))
                self.assertFalse(sent)
                self.assertIn(f"[Details rejected {status}]", out)

    def test_send_details_survives_network_and_collection_errors(self):
        sent, out = self.send(mock.Mock(side_effect=requests.exceptions.ConnectionError("down")))
        self.assertFalse(sent)
        self.assertIn("[Details failed]", out)

        with contextlib.redirect_stdout(io.StringIO()), \
                mock.patch.object(self.agent, "collect_details", side_effect=RuntimeError("psutil broke")):
            self.assertFalse(self.agent.send_details(7, TOKEN))


class MainLoopTest(AgentTestCase):
    def test_details_are_sent_on_start_and_again_after_the_interval(self):
        self.cache("5")
        self.agent.DETAILS_INTERVAL_SECONDS = 10
        backend = Backend(ingest=[Resp(200)] * 3)
        self.run_loop(backend, sleeps=3)
        self.assertEqual(self.details.call_args_list, [mock.call(5, TOKEN), mock.call(5, TOKEN)])

    def test_failed_details_are_retried_sooner(self):
        self.cache("5")
        self.agent.DETAILS_RETRY_SECONDS = 5
        details = mock.Mock(side_effect=[False, True])
        self.run_loop(Backend(ingest=[Resp(200)] * 3), sleeps=3, details=details)
        self.assertEqual(details.call_count, 2)

    def test_details_failure_does_not_stop_metrics(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(200)] * 2)
        self.run_loop(backend, sleeps=2, details=mock.Mock(return_value=False))
        self.assertEqual(backend.ids(), [5, 5])

    def test_details_are_sent_for_the_new_device_after_re_registration(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(404), Resp(200)], register=[Resp(200, {"id": 9, "deviceToken": "token-9"})])
        self.run_loop(backend, sleeps=2)
        self.assertEqual(self.details.call_args_list, [mock.call(5, TOKEN), mock.call(9, "token-9")])

    def test_sends_metrics_with_device_token_and_timeout(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(200)])

        out, _ = self.run_loop(backend, sleeps=1)

        call = backend.sent(INGEST)[0]
        self.assertEqual(call["json"], {"deviceId": 5, **METRICS})
        self.assertEqual(call["headers"]["X-Device-Token"], TOKEN)
        self.assertNotIn("X-Agent-Key", call["headers"])
        self.assertEqual(call["timeout"], 5)
        self.assertEqual(backend.sent(REGISTER), [])
        self.assertIn("[OK]", out)

    def test_backend_without_tokens_gets_metrics_with_the_shared_key(self):
        backend = Backend(ingest=[Resp(201)], register=[Resp(200, {"id": 42})])
        self.run_loop(backend, sleeps=1)
        call = backend.sent(INGEST)[0]
        self.assertEqual(call["headers"]["X-Agent-Key"], KEY)
        self.assertNotIn("X-Device-Token", call["headers"])

    def test_cached_device_without_token_picks_up_a_token_on_start(self):
        self.write_id("5")
        backend = Backend(ingest=[Resp(200)], register=[Resp(200, {"id": 5, "deviceToken": "token-5"})])
        self.run_loop(backend, sleeps=1)
        self.assertEqual(len(backend.sent(REGISTER)), 1)
        self.assertEqual(backend.sent(INGEST)[0]["headers"]["X-Device-Token"], "token-5")
        self.assertEqual(self.read_token(), "token-5")

    def test_rejected_token_registers_again_and_uses_the_new_token(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(401), Resp(200)], register=[Resp(200, {"id": 5, "deviceToken": "token-new"})])
        out, _ = self.run_loop(backend, sleeps=2)
        self.assertIn("[Token Rejected]", out)
        self.assertEqual([c["headers"]["X-Device-Token"] for c in backend.sent(INGEST)], [TOKEN, "token-new"])
        self.assertEqual(self.read_token(), "token-new")

    def test_rejected_token_of_enrolled_device_stops_the_agent(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(401)], register=[Resp(409)])
        with self.assertRaises(SystemExit) as stopped:
            self.run_loop(backend, sleeps=1)
        self.assertIn("[Already enrolled]", str(stopped.exception.code))
        self.assertFalse(os.path.exists(self.agent.DEVICE_TOKEN_FILE))

    def test_first_run_registers_and_uses_new_id(self):
        backend = Backend(ingest=[Resp(201)], register=[Resp(200, {"id": 42, "deviceToken": "token-42"})])
        self.run_loop(backend, sleeps=1)
        self.assertEqual(backend.ids(), [42])

    def test_corrupted_device_id_file_does_not_crash_on_start(self):
        self.write_id("not-a-number")
        backend = Backend(ingest=[Resp(200)], register=[Resp(200, {"id": 42})])
        self.run_loop(backend, sleeps=1)
        self.assertEqual(backend.ids(), [42])
        self.assertEqual(self.read_id(), "42")

    def test_survives_outage_timeouts_and_unexpected_errors(self):
        self.cache("5")
        backend = Backend(ingest=[requests.exceptions.ConnectionError(), requests.exceptions.Timeout(), Resp(200)])
        out, _ = self.run_loop(backend, sleeps=4, collect=[RuntimeError("boom"), *[{"deviceId": 5, **METRICS}] * 3])
        self.assertEqual(backend.ids(), [5, 5, 5])
        self.assertIn("[Connection Error]", out)
        self.assertIn("[Unexpected Error]", out)
        self.assertIn("[OK]", out)
        self.assertEqual(backend.sent(REGISTER), [])

    def test_rejected_metrics_do_not_cause_re_registration(self):
        for status in (400, 403, 500):
            with self.subTest(status=status):
                self.cache("5")
                backend = Backend(ingest=[Resp(status), Resp(200)])
                self.run_loop(backend, sleeps=2)
                self.assertEqual(backend.sent(REGISTER), [])
                self.assertEqual(self.read_id(), "5")
                self.assertEqual(self.read_token(), TOKEN)

    def test_wrong_shared_key_does_not_cause_re_registration(self):
        backend = Backend(ingest=[Resp(401), Resp(200)], register=[Resp(200, {"id": 5})])
        self.run_loop(backend, sleeps=2)
        self.assertEqual(len(backend.sent(REGISTER)), 1)
        self.assertEqual(backend.ids(), [5, 5])

    def test_re_registers_when_device_was_deleted(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(404), Resp(200)], register=[Resp(200, {"id": 9, "deviceToken": "token-9"})])
        self.run_loop(backend, sleeps=2)
        self.assertEqual(backend.ids(), [5, 9])
        self.assertEqual(self.read_id(), "9")
        self.assertEqual(self.read_token(), "token-9")

    def test_re_registration_survives_backend_outage(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(404), Resp(200)],
                          register=[requests.exceptions.ConnectionError(), Resp(200, {"id": 9, "deviceToken": "token-9"})])
        self.run_loop(backend, sleeps=3)
        self.assertEqual(backend.ids(), [5, 9])

    def test_stops_when_deleted_device_is_blocked(self):
        self.cache("5")
        backend = Backend(ingest=[Resp(404)], register=[Resp(403)])
        with contextlib.redirect_stdout(io.StringIO()), \
                mock.patch.object(self.agent.requests, "post", side_effect=backend.post), \
                mock.patch.object(self.agent.time, "sleep") as sleep, \
                mock.patch.object(self.agent, "send_details", return_value=True), \
                mock.patch.object(self.agent, "collect_metrics", side_effect=lambda device_id: {"deviceId": device_id, **METRICS}):
            with self.assertRaises(SystemExit):
                self.agent.main()
        self.assertEqual(backend.ids(), [5])
        self.assertEqual(len(backend.sent(REGISTER)), 1)
        self.assertFalse(os.path.exists(self.agent.DEVICE_ID_FILE))
        self.assertFalse(os.path.exists(self.agent.DEVICE_TOKEN_FILE))
        sleep.assert_not_called()


if __name__ == "__main__":
    unittest.main()
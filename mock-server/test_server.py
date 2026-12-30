#!/usr/bin/env python3
"""Tests for the authenticated mock backend."""

import json
import sqlite3
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import server  # noqa: E402


class QuietHandler(server.Handler):
    def log_message(self, fmt, *args):
        pass


def sample_payload(device_id="device-1", batch_id="batch-1", device_name="Mi Telefono"):
    payload = {
        "device_id": device_id,
        "batch_id": batch_id,
        "sent_at": 1000,
        "locations": [
            {
                "id": 1,
                "ts": 1000,
                "lat": -34.6037,
                "lon": -58.3816,
                "accuracy": 12.5,
                "altitude": None,
                "speed": None,
                "provider": "gps",
            }
        ],
        "notifications": [
            {
                "id": 1,
                "key": "0|com.example|1|null|10",
                "package": "com.example",
                "app_label": "Example",
                "title": "Hola",
                "text": "Mensaje",
                "big_text": None,
                "text_lines": None,
                "sub_text": None,
                "category": "msg",
                "post_time": 1000,
                "logged_at": 1001,
                "ongoing": False,
            }
        ],
    }
    if device_name is not None:
        payload["device_name"] = device_name
    return payload


class ServerTest(unittest.TestCase):

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        server.DB_PATH = Path(self.tmp.name) / "test.db"
        server.TOKEN = "test-secret"
        self.httpd = server.ThreadingHTTPServer(("127.0.0.1", 0), QuietHandler)
        self.port = self.httpd.server_address[1]
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.httpd.shutdown()
        self.httpd.server_close()
        self.thread.join(timeout=5)
        self.tmp.cleanup()

    def request(self, method, path, payload=None, token="test-secret"):
        headers = {}
        data = None
        if payload is not None:
            data = json.dumps(payload).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if token is not None:
            headers["Authorization"] = f"Bearer {token}"
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}{path}",
            data=data,
            headers=headers,
            method=method,
        )
        try:
            with urllib.request.urlopen(req, timeout=5) as response:
                return response.status, json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            raw = error.read()
            return error.code, json.loads(raw.decode("utf-8")) if raw else {}

    def test_health_public_and_protected_endpoints_need_token(self):
        status, _ = self.request("GET", "/health", token=None)
        self.assertEqual(200, status)
        for method, path in (
            ("GET", "/api/devices"),
            ("GET", "/stats"),
            ("POST", "/api/ingest"),
        ):
            status, body = self.request(method, path, token=None)
            self.assertEqual(401, status, path)
            self.assertEqual("unauthorized", body["error"])
        status, _ = self.request("GET", "/api/devices", token="wrong")
        self.assertEqual(401, status)

    def test_ingest_registers_device_and_reads_back(self):
        status, body = self.request("POST", "/api/ingest", sample_payload())
        self.assertEqual(200, status)
        self.assertEqual("Mi Telefono", body["device"]["display_name"])
        self.assertEqual({"locations": 1, "notifications": 1}, body["inserted"])

        status, duplicate = self.request("POST", "/api/ingest", sample_payload())
        self.assertEqual(200, status)
        self.assertEqual({"locations": 0, "notifications": 0}, duplicate["inserted"])
        self.assertEqual({"locations": 1, "notifications": 1}, duplicate["duplicates"])

        status, devices_body = self.request("GET", "/api/devices")
        self.assertEqual(200, status)
        self.assertEqual(1, len(devices_body["devices"]))
        device = devices_body["devices"][0]
        self.assertEqual("device-1", device["device_id"])
        self.assertEqual("Mi Telefono", device["display_name"])
        self.assertEqual(1, device["locations"])
        self.assertEqual(1, device["notifications"])
        self.assertAlmostEqual(-34.6037, device["latest_location"]["lat"])
        self.assertAlmostEqual(-58.3816, device["latest_location"]["lon"])

        status, locations_body = self.request("GET", "/api/devices/device-1/locations")
        self.assertEqual(200, status)
        self.assertEqual(1, locations_body["count"])
        self.assertEqual(1, locations_body["locations"][0]["id"])
        self.assertEqual("gps", locations_body["locations"][0]["provider"])

        status, notifications_body = self.request(
            "GET", "/api/devices/device-1/notifications"
        )
        self.assertEqual(200, status)
        self.assertEqual(1, notifications_body["count"])
        notification = notifications_body["notifications"][0]
        self.assertEqual("com.example", notification["package"])
        self.assertEqual("Hola", notification["title"])
        self.assertFalse(notification["ongoing"])

    def test_ingest_without_name_preserves_alias(self):
        status, _ = self.request("POST", "/api/ingest", sample_payload(device_name="Alias"))
        self.assertEqual(200, status)
        second = sample_payload(batch_id="batch-2", device_name=None)
        second["locations"][0]["id"] = 2
        second["locations"][0]["ts"] = 2000
        second["notifications"] = []
        status, _ = self.request("POST", "/api/ingest", second)
        self.assertEqual(200, status)

        status, devices_body = self.request("GET", "/api/devices")
        self.assertEqual(200, status)
        device = devices_body["devices"][0]
        self.assertEqual("Alias", device["display_name"])
        self.assertEqual(2, device["locations"])
        self.assertEqual(2, device["latest_location"]["id"])

    def test_limits_unknown_device_and_bad_limit(self):
        status, _ = self.request("POST", "/api/ingest", sample_payload())
        self.assertEqual(200, status)

        status, body = self.request("GET", "/api/devices/device-1/locations?limit=1")
        self.assertEqual(200, status)
        self.assertEqual(1, body["count"])

        status, body = self.request("GET", "/api/devices/device-1/locations?limit=0")
        self.assertEqual(400, status)
        self.assertEqual("invalid_limit", body["error"])

        status, body = self.request("GET", "/api/devices/unknown/locations")
        self.assertEqual(404, status)
        self.assertEqual("device_not_found", body["error"])

    def test_pagination_cursor_and_date_filters(self):
        def loc(row_id, ts):
            return {
                "id": row_id,
                "ts": ts,
                "lat": -34.6 - row_id * 0.001,
                "lon": -58.4,
                "accuracy": 10.0,
                "altitude": None,
                "speed": None,
                "provider": "gps",
            }

        payload = sample_payload()
        payload["locations"] = [
            loc(1, 1000),
            loc(2, 2000),
            loc(3, 2000),
            loc(4, 3000),
            loc(5, None),
        ]
        payload["notifications"] = []
        status, _ = self.request("POST", "/api/ingest", payload)
        self.assertEqual(200, status)

        status, body = self.request("GET", "/api/devices/device-1/locations?limit=2")
        self.assertEqual(200, status)
        self.assertTrue(body["has_more"])
        self.assertEqual([4, 3], [row["id"] for row in body["locations"]])

        status, body = self.request(
            "GET",
            "/api/devices/device-1/locations?limit=2&before_ts=2000&before_id=3",
        )
        self.assertEqual(200, status)
        self.assertTrue(body["has_more"])
        self.assertEqual([2, 1], [row["id"] for row in body["locations"]])

        status, body = self.request(
            "GET",
            "/api/devices/device-1/locations?limit=2&before_ts=1000&before_id=1",
        )
        self.assertEqual(200, status)
        self.assertFalse(body["has_more"])
        self.assertEqual([5], [row["id"] for row in body["locations"]])

        status, body = self.request(
            "GET",
            "/api/devices/device-1/locations?limit=2&before_ts=3000&before_id=4",
        )
        self.assertEqual(200, status)
        self.assertEqual([3, 2], [row["id"] for row in body["locations"]])

        status, body = self.request("GET", "/api/devices/device-1/locations?limit=2&before_null=1&before_id=5")
        self.assertEqual(200, status)
        self.assertFalse(body["has_more"])
        self.assertEqual(0, body["count"])

        status, body = self.request(
            "GET", "/api/devices/device-1/locations?from=2000&to=3000&limit=10"
        )
        self.assertEqual(200, status)
        self.assertFalse(body["has_more"])
        self.assertEqual([3, 2], [row["id"] for row in body["locations"]])

        status, body = self.request("GET", "/api/devices/device-1/locations?from=3000&to=2000")
        self.assertEqual(400, status)
        self.assertEqual("invalid_range", body["error"])

        status, body = self.request("GET", "/api/devices/device-1/locations?from=abc")
        self.assertEqual(400, status)
        self.assertEqual("invalid_from", body["error"])

        status, body = self.request("GET", "/api/devices/device-1/locations?before_ts=1000")
        self.assertEqual(400, status)
        self.assertEqual("invalid_cursor", body["error"])

    def test_notifications_pagination_and_post_time_filter(self):
        payload = sample_payload()
        payload["locations"] = []
        base = payload["notifications"][0]
        items = []
        for row_id, post_time in ((1, 100), (2, 200), (3, 200)):
            item = dict(base)
            item["id"] = row_id
            item["post_time"] = post_time
            item["title"] = f"n{row_id}"
            items.append(item)
        payload["notifications"] = items
        status, _ = self.request("POST", "/api/ingest", payload)
        self.assertEqual(200, status)

        status, body = self.request("GET", "/api/devices/device-1/notifications?limit=2")
        self.assertEqual(200, status)
        self.assertTrue(body["has_more"])
        self.assertEqual([3, 2], [row["id"] for row in body["notifications"]])

        status, body = self.request(
            "GET",
            "/api/devices/device-1/notifications?limit=2&before_ts=200&before_id=2",
        )
        self.assertEqual(200, status)
        self.assertFalse(body["has_more"])
        self.assertEqual([1], [row["id"] for row in body["notifications"]])

        status, body = self.request(
            "GET", "/api/devices/device-1/notifications?from=100&to=200&limit=10"
        )
        self.assertEqual(200, status)
        self.assertEqual([1], [row["id"] for row in body["notifications"]])

    def test_connect_backfills_devices_from_legacy_tables(self):
        conn = sqlite3.connect(server.DB_PATH)
        conn.executescript(
            """
            CREATE TABLE locations (
                device_id TEXT NOT NULL, id INTEGER NOT NULL, ts INTEGER, lat REAL, lon REAL,
                accuracy REAL, altitude REAL, speed REAL, provider TEXT,
                received_at INTEGER NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY (device_id, id)
            );
            """
        )
        conn.execute(
            "INSERT INTO locations VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            ("legacy-device", 1, 1000, -34.0, -58.0, 10.0, None, None, "gps", 111, "{}"),
        )
        conn.commit()
        conn.close()

        migrated = server.connect()
        try:
            devices_body = server.list_devices(migrated)
        finally:
            migrated.close()
        self.assertEqual(1, len(devices_body["devices"]))
        device = devices_body["devices"][0]
        self.assertEqual("legacy-device", device["device_id"])
        self.assertEqual("legacy-device", device["display_name"])
        self.assertEqual(1, device["locations"])


if __name__ == "__main__":
    unittest.main()

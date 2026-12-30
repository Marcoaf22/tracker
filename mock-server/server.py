#!/usr/bin/env python3
"""Mock backend for Tracker: authenticated ingest and receiver read endpoints."""

import hmac
import json
import os
import sqlite3
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlparse

HOST = os.environ.get("MOCK_HOST", "127.0.0.1")
PORT = int(os.environ.get("MOCK_PORT", "8787"))
DB_PATH = Path(os.environ.get("MOCK_DB", Path(__file__).with_name("data.db")))
TOKEN = os.environ.get("MOCK_TOKEN", "").strip()
MAX_BODY = 8 * 1024 * 1024
DEFAULT_LOCATION_LIMIT = 5000
DEFAULT_NOTIFICATION_LIMIT = 2000
MAX_LIMIT = 10000

SCHEMA = """
CREATE TABLE IF NOT EXISTS locations (
    device_id TEXT NOT NULL,
    id INTEGER NOT NULL,
    ts INTEGER,
    lat REAL,
    lon REAL,
    accuracy REAL,
    altitude REAL,
    speed REAL,
    provider TEXT,
    received_at INTEGER NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (device_id, id)
);
CREATE TABLE IF NOT EXISTS notifications (
    device_id TEXT NOT NULL,
    id INTEGER NOT NULL,
    key TEXT,
    package_name TEXT,
    app_label TEXT,
    title TEXT,
    text TEXT,
    big_text TEXT,
    text_lines TEXT,
    sub_text TEXT,
    category TEXT,
    post_time INTEGER,
    logged_at INTEGER,
    ongoing INTEGER,
    received_at INTEGER NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (device_id, id)
);
CREATE TABLE IF NOT EXISTS batches (
    device_id TEXT NOT NULL,
    batch_id TEXT NOT NULL,
    received_at INTEGER NOT NULL,
    locations INTEGER NOT NULL,
    notifications INTEGER NOT NULL,
    PRIMARY KEY (device_id, batch_id)
);
CREATE TABLE IF NOT EXISTS devices (
    device_id TEXT PRIMARY KEY,
    display_name TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL
);
"""


def connect():
    conn = sqlite3.connect(DB_PATH, timeout=15)
    conn.execute("PRAGMA journal_mode=WAL")
    conn.executescript(SCHEMA)
    backfill_devices(conn)
    return conn


def backfill_devices(conn):
    with conn:
        for table in ("locations", "notifications"):
            rows = conn.execute(
                f"SELECT device_id, MIN(received_at), MAX(received_at) FROM {table} GROUP BY device_id"
            ).fetchall()
            for device_id, first_seen, last_seen in rows:
                conn.execute(
                    """
                    INSERT OR IGNORE INTO devices (device_id, display_name, created_at, last_seen_at)
                    VALUES (?, ?, ?, ?)
                    """,
                    (device_id, device_id, first_seen or last_seen, last_seen or first_seen),
                )


def as_int(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def as_float(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def as_text(value):
    if value is None:
        return None
    if isinstance(value, (dict, list)):
        return json.dumps(value, ensure_ascii=False)
    return str(value)


def upsert_device(conn, device_id, device_name, at):
    conn.execute(
        """
        INSERT INTO devices (device_id, display_name, created_at, last_seen_at)
        VALUES (?, COALESCE(?, ?), ?, ?)
        ON CONFLICT(device_id) DO UPDATE SET
            display_name = COALESCE(?, devices.display_name),
            last_seen_at = excluded.last_seen_at
        """,
        (device_id, device_name, device_id, at, at, device_name),
    )


def ingest(conn, body):
    if not isinstance(body, dict):
        raise ValueError("El cuerpo debe ser un objeto JSON")
    device_id = body.get("device_id")
    if not isinstance(device_id, str) or not device_id.strip():
        raise ValueError("Falta device_id")
    device_id = device_id.strip()[:128]
    device_name = as_text(body.get("device_name"))
    if device_name is not None:
        device_name = device_name.strip()[:80] or None
    batch_id = as_text(body.get("batch_id")) or ""
    locations = body.get("locations") or []
    notifications = body.get("notifications") or []
    if not isinstance(locations, list) or not isinstance(notifications, list):
        raise ValueError("locations y notifications deben ser listas")

    received_at = int(time.time() * 1000)
    inserted_locations = 0
    inserted_notifications = 0
    with conn:
        upsert_device(conn, device_id, device_name, received_at)
        for item in locations:
            if not isinstance(item, dict) or as_int(item.get("id")) is None:
                continue
            record_id = as_int(item.get("id"))
            cur = conn.execute(
                """
                INSERT OR IGNORE INTO locations
                (device_id, id, ts, lat, lon, accuracy, altitude, speed, provider, received_at, payload)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    device_id,
                    record_id,
                    as_int(item.get("ts")),
                    as_float(item.get("lat")),
                    as_float(item.get("lon")),
                    as_float(item.get("accuracy")),
                    as_float(item.get("altitude")),
                    as_float(item.get("speed")),
                    as_text(item.get("provider")),
                    received_at,
                    json.dumps(item, ensure_ascii=False),
                ),
            )
            inserted_locations += cur.rowcount
        for item in notifications:
            if not isinstance(item, dict) or as_int(item.get("id")) is None:
                continue
            record_id = as_int(item.get("id"))
            cur = conn.execute(
                """
                INSERT OR IGNORE INTO notifications
                (device_id, id, key, package_name, app_label, title, text, big_text,
                 text_lines, sub_text, category, post_time, logged_at, ongoing,
                 received_at, payload)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    device_id,
                    record_id,
                    as_text(item.get("key")),
                    as_text(item.get("package")),
                    as_text(item.get("app_label")),
                    as_text(item.get("title")),
                    as_text(item.get("text")),
                    as_text(item.get("big_text")),
                    as_text(item.get("text_lines")),
                    as_text(item.get("sub_text")),
                    as_text(item.get("category")),
                    as_int(item.get("post_time")),
                    as_int(item.get("logged_at")),
                    1 if item.get("ongoing") else 0,
                    received_at,
                    json.dumps(item, ensure_ascii=False),
                ),
            )
            inserted_notifications += cur.rowcount
        if batch_id:
            conn.execute(
                "INSERT OR IGNORE INTO batches (device_id, batch_id, received_at, locations, notifications) VALUES (?, ?, ?, ?, ?)",
                (device_id, batch_id, received_at, len(locations), len(notifications)),
            )

    return {
        "ok": True,
        "batch_id": batch_id,
        "device": {"device_id": device_id, "display_name": device_name or device_id},
        "received": {"locations": len(locations), "notifications": len(notifications)},
        "inserted": {"locations": inserted_locations, "notifications": inserted_notifications},
        "duplicates": {
            "locations": len(locations) - inserted_locations,
            "notifications": len(notifications) - inserted_notifications,
        },
    }


def device_exists(conn, device_id):
    row = conn.execute(
        "SELECT 1 FROM devices WHERE device_id = ?", (device_id,)
    ).fetchone()
    return row is not None


def latest_location(conn, device_id):
    row = conn.execute(
        """
        SELECT id, ts, lat, lon, accuracy, altitude, speed, provider
        FROM locations WHERE device_id = ?
        ORDER BY ts DESC, id DESC LIMIT 1
        """,
        (device_id,),
    ).fetchone()
    if row is None:
        return None
    return {
        "id": row[0],
        "ts": row[1],
        "lat": row[2],
        "lon": row[3],
        "accuracy": row[4],
        "altitude": row[5],
        "speed": row[6],
        "provider": row[7],
    }


def list_devices(conn):
    rows = conn.execute(
        """
        SELECT d.device_id, d.display_name, d.created_at, d.last_seen_at,
            (SELECT COUNT(*) FROM locations l WHERE l.device_id = d.device_id) AS locations_count,
            (SELECT COUNT(*) FROM notifications n WHERE n.device_id = d.device_id) AS notifications_count
        FROM devices d
        ORDER BY d.last_seen_at DESC, d.device_id
        """
    ).fetchall()
    devices = []
    for device_id, display_name, created_at, last_seen_at, locations_count, notifications_count in rows:
        devices.append(
            {
                "device_id": device_id,
                "display_name": display_name or device_id,
                "created_at": created_at,
                "last_seen_at": last_seen_at,
                "locations": locations_count,
                "notifications": notifications_count,
                "latest_location": latest_location(conn, device_id),
            }
        )
    return {"ok": True, "devices": devices}


def fetch_page(conn, table, ts_column, columns, device_id, options):
    where = ["device_id = ?"]
    params = [device_id]
    if options["from"] is not None:
        where.append(f"{ts_column} >= ?")
        params.append(options["from"])
    if options["to"] is not None:
        where.append(f"{ts_column} < ?")
        params.append(options["to"])
    cursor = options["cursor"]
    if cursor is not None:
        if cursor["null_ts"]:
            where.append(f"{ts_column} IS NULL")
            where.append("id < ?")
            params.append(cursor["id"])
        else:
            if options["from"] is None and options["to"] is None:
                where.append(f"({ts_column} < ? OR ({ts_column} = ? AND id < ?) OR {ts_column} IS NULL)")
            else:
                where.append(f"({ts_column} < ? OR ({ts_column} = ? AND id < ?))")
            params.extend([cursor["ts"], cursor["ts"], cursor["id"]])
    limit = options["limit"]
    params.append(limit + 1)
    sql = (
        f"SELECT {columns} FROM {table} WHERE "
        + " AND ".join(where)
        + f" ORDER BY {ts_column} DESC, id DESC LIMIT ?"
    )
    rows = conn.execute(sql, params).fetchall()
    has_more = len(rows) > limit
    return rows[:limit], has_more


def device_locations(conn, device_id, options):
    rows, has_more = fetch_page(
        conn,
        "locations",
        "ts",
        "id, ts, lat, lon, accuracy, altitude, speed, provider",
        device_id,
        options,
    )
    locations = [
        {
            "id": row[0],
            "ts": row[1],
            "lat": row[2],
            "lon": row[3],
            "accuracy": row[4],
            "altitude": row[5],
            "speed": row[6],
            "provider": row[7],
        }
        for row in rows
    ]
    return {
        "ok": True,
        "device_id": device_id,
        "count": len(locations),
        "has_more": has_more,
        "locations": locations,
    }


def device_notifications(conn, device_id, options):
    rows, has_more = fetch_page(
        conn,
        "notifications",
        "post_time",
        "id, key, package_name, app_label, title, text, big_text, text_lines, "
        "sub_text, category, post_time, logged_at, ongoing, received_at",
        device_id,
        options,
    )
    notifications = [
        {
            "id": row[0],
            "key": row[1],
            "package": row[2],
            "app_label": row[3],
            "title": row[4],
            "text": row[5],
            "big_text": row[6],
            "text_lines": row[7],
            "sub_text": row[8],
            "category": row[9],
            "post_time": row[10],
            "logged_at": row[11],
            "ongoing": bool(row[12]),
            "received_at": row[13],
        }
        for row in rows
    ]
    return {
        "ok": True,
        "device_id": device_id,
        "count": len(notifications),
        "has_more": has_more,
        "notifications": notifications,
    }


def stats(conn):
    result = {"ok": True, "devices": {}}
    for table in ("locations", "notifications"):
        rows = conn.execute(
            f"SELECT device_id, COUNT(*), MIN(received_at), MAX(received_at) FROM {table} GROUP BY device_id"
        ).fetchall()
        for device_id, count, first, last in rows:
            entry = result["devices"].setdefault(
                device_id, {"locations": 0, "notifications": 0, "batches": 0}
            )
            entry[table] = count
            if table == "locations":
                entry["first_received_at"] = first
                entry["last_received_at"] = last
    rows = conn.execute("SELECT device_id, COUNT(*) FROM batches GROUP BY device_id").fetchall()
    for device_id, count in rows:
        result["devices"].setdefault(
            device_id, {"locations": 0, "notifications": 0, "batches": 0}
        )["batches"] = count
    result["total_locations"] = conn.execute("SELECT COUNT(*) FROM locations").fetchone()[0]
    result["total_notifications"] = conn.execute("SELECT COUNT(*) FROM notifications").fetchone()[0]
    return result


def parse_limit(query, default):
    raw = query.get("limit", [None])[0]
    if raw is None:
        return default
    try:
        value = int(raw)
    except (TypeError, ValueError):
        return None
    if value < 1 or value > MAX_LIMIT:
        return None
    return value


def parse_optional_int(text):
    if text is None:
        return None
    try:
        value = int(text.strip())
    except (AttributeError, TypeError, ValueError):
        return None
    if value < -9223372036854775808 or value > 9223372036854775807:
        return None
    return value


def parse_page_options(query, limit):
    raw_from = query.get("from", [None])[0]
    raw_to = query.get("to", [None])[0]
    start = None
    end = None
    if raw_from is not None:
        start = parse_optional_int(raw_from)
        if start is None:
            return None, "invalid_from"
    if raw_to is not None:
        end = parse_optional_int(raw_to)
        if end is None:
            return None, "invalid_to"
    if start is not None and end is not None and start >= end:
        return None, "invalid_range"
    raw_before_ts = query.get("before_ts", [None])[0]
    raw_before_id = query.get("before_id", [None])[0]
    raw_before_null = query.get("before_null", [None])[0]
    if raw_before_null is not None and raw_before_null not in ("0", "1"):
        return None, "invalid_cursor"
    cursor = None
    if raw_before_ts is not None or raw_before_id is not None or raw_before_null is not None:
        if raw_before_null == "1":
            if raw_before_ts is not None:
                return None, "invalid_cursor"
            before_id = parse_optional_int(raw_before_id)
            if before_id is None:
                return None, "invalid_cursor"
            cursor = {"null_ts": True, "id": before_id}
        else:
            if raw_before_null == "0":
                return None, "invalid_cursor"
            before_ts = parse_optional_int(raw_before_ts)
            before_id = parse_optional_int(raw_before_id)
            if before_ts is None or before_id is None:
                return None, "invalid_cursor"
            cursor = {"null_ts": False, "ts": before_ts, "id": before_id}
    return {"limit": limit, "from": start, "to": end, "cursor": cursor}, None


def is_authorized(headers):
    if not TOKEN:
        return False
    value = (headers.get("Authorization") or "").strip()
    if not value.startswith("Bearer "):
        return False
    provided = value[len("Bearer "):].strip()
    return hmac.compare_digest(provided.encode("utf-8"), TOKEN.encode("utf-8"))


class Handler(BaseHTTPRequestHandler):
    server_version = "TrackerMock/2.0"

    def log_message(self, fmt, *args):
        print(f"[{time.strftime('%H:%M:%S')}] {self.address_string()} {fmt % args}", flush=True)

    def send_json(self, code, payload):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def require_auth(self):
        if is_authorized(self.headers):
            return True
        self.send_json(401, {"ok": False, "error": "unauthorized"})
        return False

    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path
        if path == "/health":
            self.send_json(200, {"ok": True, "service": "tracker-mock", "time": int(time.time() * 1000)})
            return
        if not self.require_auth():
            return

        if path == "/stats":
            conn = connect()
            try:
                self.send_json(200, stats(conn))
            finally:
                conn.close()
            return

        parts = [unquote(part) for part in path.split("/") if part]
        if parts == ["api", "devices"]:
            conn = connect()
            try:
                self.send_json(200, list_devices(conn))
            finally:
                conn.close()
            return
        if len(parts) == 4 and parts[0] == "api" and parts[1] == "devices" and parts[3] in (
            "locations",
            "notifications",
        ):
            device_id = parts[2]
            query = parse_qs(parsed.query, keep_blank_values=True)
            if parts[3] == "locations":
                limit = parse_limit(query, DEFAULT_LOCATION_LIMIT)
            else:
                limit = parse_limit(query, DEFAULT_NOTIFICATION_LIMIT)
            if limit is None:
                self.send_json(400, {"ok": False, "error": "invalid_limit"})
                return
            options, error = parse_page_options(query, limit)
            if error is not None:
                self.send_json(400, {"ok": False, "error": error})
                return
            conn = connect()
            try:
                if not device_exists(conn, device_id):
                    self.send_json(404, {"ok": False, "error": "device_not_found"})
                    return
                if parts[3] == "locations":
                    payload = device_locations(conn, device_id, options)
                else:
                    payload = device_notifications(conn, device_id, options)
                self.send_json(200, payload)
            finally:
                conn.close()
            return

        self.send_json(404, {"ok": False, "error": "not_found"})

    def do_POST(self):
        if not self.require_auth():
            return
        path = urlparse(self.path).path
        if path != "/api/ingest":
            self.send_json(404, {"ok": False, "error": "not_found"})
            return
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            self.send_json(400, {"ok": False, "error": "invalid_content_length"})
            return
        if length <= 0 or length > MAX_BODY:
            self.send_json(413 if length > MAX_BODY else 400, {"ok": False, "error": "invalid_body_size"})
            return
        raw = self.rfile.read(length)
        try:
            body = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            self.send_json(400, {"ok": False, "error": "invalid_json"})
            return
        conn = connect()
        try:
            result = ingest(conn, body)
        except ValueError as error:
            self.send_json(400, {"ok": False, "error": str(error)})
            return
        except Exception as error:  # noqa: BLE001
            print(f"ingest error: {type(error).__name__}: {error}", flush=True)
            self.send_json(500, {"ok": False, "error": "internal_error"})
            return
        finally:
            conn.close()
        self.send_json(200, result)


def main():
    if not TOKEN:
        print("ERROR: defini MOCK_TOKEN para iniciar el servidor", flush=True)
        raise SystemExit(2)
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    conn = connect()
    conn.close()
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    print(f"Tracker mock server en http://{HOST}:{PORT} · DB {DB_PATH} · auth Bearer activa", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("Deteniendo servidor", flush=True)
    finally:
        server.server_close()


if __name__ == "__main__":
    main()

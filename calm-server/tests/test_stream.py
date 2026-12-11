"""SSE needs a real server (TestClient buffers whole responses), so start uvicorn in a thread."""

import json
import socket
import threading
import time

import httpx
import pytest
import uvicorn

from .conftest import PAIRING_CODE, uid, upsert


@pytest.fixture
def live_server(app):
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    server = uvicorn.Server(uvicorn.Config(app, log_level="warning", timeout_graceful_shutdown=1))
    thread = threading.Thread(target=server.run, kwargs={"sockets": [sock]}, daemon=True)
    thread.start()
    deadline = time.time() + 10
    while not server.started:
        assert time.time() < deadline, "server did not start"
        time.sleep(0.05)
    yield f"http://127.0.0.1:{port}"
    server.should_exit = True
    thread.join(timeout=10)


def _register(base):
    r = httpx.post(f"{base}/v1/devices", json={"name": "t", "platform": "android",
                                               "pairing_code": PAIRING_CODE})
    return {"Authorization": f"Bearer {r.json()['token']}"}


def test_stream_emits_changed_and_pings(live_server):
    headers = _register(live_server)
    events: list[str] = []
    got_change = threading.Event()

    def listen():
        with httpx.stream("GET", f"{live_server}/v1/sync/stream", headers=headers,
                          timeout=10) as r:
            assert r.status_code == 200
            assert r.headers["content-type"].startswith("text/event-stream")
            buf = ""
            for chunk in r.iter_text():
                buf += chunk
                while "\n\n" in buf:
                    msg, buf = buf.split("\n\n", 1)
                    events.append(msg)
                    if msg.startswith("event: changed"):
                        got_change.set()
                        return

    t = threading.Thread(target=listen, daemon=True)
    t.start()
    time.sleep(1.2)  # long enough for at least one ping (interval 0.5 s in tests)
    r = httpx.post(f"{live_server}/v1/sync/push", headers=headers,
                   json={"mutations": [upsert("label", uid(), {"name": "x"})]})
    assert r.json()["results"][0]["status"] == "applied"
    assert got_change.wait(5), events
    t.join(5)

    assert ": ping" in events
    changed = events[-1].split("\n")
    assert changed[0] == "event: changed"
    assert json.loads(changed[1].removeprefix("data: ")) == {"cursor": "1"}


def test_stream_requires_auth(live_server):
    r = httpx.get(f"{live_server}/v1/sync/stream")
    assert r.status_code == 401

"""In-process pub/sub for the SSE stream (`GET /v1/sync/stream`).

Push handlers run in a worker thread, so publishing hands the message to each
subscriber's event loop with call_soon_threadsafe.
"""

from __future__ import annotations

import asyncio
import threading


class Broker:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._subs: set[tuple[asyncio.AbstractEventLoop, asyncio.Queue]] = set()

    def subscribe(self) -> tuple[asyncio.AbstractEventLoop, asyncio.Queue]:
        sub = (asyncio.get_running_loop(), asyncio.Queue(maxsize=100))
        with self._lock:
            self._subs.add(sub)
        return sub

    def unsubscribe(self, sub) -> None:
        with self._lock:
            self._subs.discard(sub)

    def publish(self, cursor: str) -> None:
        with self._lock:
            subs = list(self._subs)
        for loop, queue in subs:
            try:
                loop.call_soon_threadsafe(_offer, queue, cursor)
            except RuntimeError:  # loop already closed
                self.unsubscribe((loop, queue))


def _offer(queue: asyncio.Queue, cursor: str) -> None:
    # A slow client only needs the newest cursor; drop the oldest if full.
    if queue.full():
        queue.get_nowait()
    queue.put_nowait(cursor)

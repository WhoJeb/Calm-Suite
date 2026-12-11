"""Run the server on one or more addresses (CALM_HOST may be comma-separated).

uvicorn's CLI only takes one --host, so we bind each address ourselves and hand
all the sockets to a single uvicorn server (one process, one in-memory SSE broker).
"""

from __future__ import annotations

import logging
import socket
import sys

import uvicorn

from .config import ConfigError, Settings
from .main import create_app


def bind(host: str, port: int) -> socket.socket:
    family = socket.AF_INET6 if ":" in host else socket.AF_INET
    sock = socket.socket(family, socket.SOCK_STREAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind((host, port))
    sock.listen(128)
    sock.set_inheritable(True)
    return sock


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")
    try:
        settings = Settings.from_env()
    except ConfigError as e:
        print(f"calm-server: {e}", file=sys.stderr)
        raise SystemExit(2) from None

    sockets = []
    for host in settings.hosts:
        try:
            sockets.append(bind(host, settings.port))
        except OSError as e:
            print(f"calm-server: cannot listen on {host}:{settings.port}: {e}", file=sys.stderr)
            raise SystemExit(1) from None
        print(f"calm-server: listening on http://{host}:{settings.port}", file=sys.stderr)

    app = create_app(settings)
    config = uvicorn.Config(app, log_level="info", timeout_graceful_shutdown=3,
                            server_header=False, proxy_headers=False)
    uvicorn.Server(config).run(sockets=sockets)


if __name__ == "__main__":
    main()

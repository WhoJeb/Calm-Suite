"""`uv run calm-dashboard`: start the dashboard on DASHBOARD_HOST:DASHBOARD_PORT."""

from __future__ import annotations

import logging
import sys

import uvicorn

from .config import Config, ConfigError
from .main import create_app


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")
    try:
        config = Config.from_env()
    except ConfigError as e:
        print(f"calm-dashboard: {e}", file=sys.stderr)
        raise SystemExit(2) from None
    app = create_app(config)
    print(f"calm-dashboard: http://{config.host}:{config.port} (calm-server at {config.calm_server_url})",
          file=sys.stderr)
    uvicorn.run(app, host=config.host, port=config.port, log_level="info",
                server_header=False, proxy_headers=False, timeout_graceful_shutdown=3)


if __name__ == "__main__":
    main()

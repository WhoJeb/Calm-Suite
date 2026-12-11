# calm-server image for Tower (built and run by deploy/tower.sh).
FROM python:3.12-slim

COPY --from=ghcr.io/astral-sh/uv:0.13 /uv /usr/local/bin/uv

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PROJECT_ENVIRONMENT=/app/.venv \
    PYTHONUNBUFFERED=1

WORKDIR /app
COPY pyproject.toml uv.lock README.md ./
RUN uv sync --frozen --no-dev --extra postgres --no-install-project
COPY src ./src
# Database migrations: the server runs `alembic upgrade head` from these on every start.
COPY alembic.ini ./
COPY alembic ./alembic
RUN uv sync --frozen --no-dev --extra postgres

RUN useradd --system --uid 10001 calm
USER calm

# Inside the container listen on all interfaces; docker-compose publishes the
# port on the host's 127.0.0.1 only, and `tailscale serve` fronts it.
ENV CALM_HOST=0.0.0.0 CALM_PORT=8787
EXPOSE 8787
HEALTHCHECK --interval=30s --timeout=3s CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8787/v1/health')"
CMD ["/app/.venv/bin/python", "-m", "calm_server.serve"]

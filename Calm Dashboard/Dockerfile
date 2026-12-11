# Calm Dashboard image for Tower (built and run by deploy/tower.sh).
# Stage 1 builds the SvelteKit web app to static files; stage 2 is the FastAPI
# backend, which serves those files and the /api routes from one port.

FROM node:22-slim AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM python:3.12-slim

COPY --from=ghcr.io/astral-sh/uv:0.13 /uv /usr/local/bin/uv

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PROJECT_ENVIRONMENT=/app/.venv \
    PYTHONUNBUFFERED=1

WORKDIR /app
COPY server/pyproject.toml server/uv.lock ./
RUN uv sync --frozen --no-dev --extra postgres --no-install-project
COPY server/ ./
RUN uv sync --frozen --no-dev --extra postgres

COPY --from=web /web/build /app/web

RUN useradd --system --uid 10001 calm && mkdir -p /app/data && chown calm /app/data
USER calm

# Inside the container listen on all interfaces; deploy/tower.sh publishes the
# port on the host's 127.0.0.1 only, and `tailscale serve` fronts it.
ENV DASHBOARD_HOST=0.0.0.0 DASHBOARD_PORT=8788 DASHBOARD_WEB_DIR=/app/web
EXPOSE 8788
HEALTHCHECK --interval=30s --timeout=3s CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8788/api/health')"
CMD ["/app/.venv/bin/calm-dashboard"]

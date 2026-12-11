"""Calm Notes: pages, blocks and databases (spec: `Calm Notes/spec.md`).

What lives where:
- db.py          Notes' own SQLAlchemy Base, sessions, and the SSE broker hook
- fields.py      the syncable fields of each table, and how incoming values are checked
- errors.py      Notes' error kinds (adds `ambiguous` + `candidates`, `too_large`)
- tree.py        walking the page tree: ancestors, home parent, breadcrumb path
- models.py      the tables (all prefixed `notes_`, so they never clash with Calm Time's)
- positions.py   fractional position keys (ordering siblings)
- richtext.py    rich-text runs and their normal form
- merge.py       the three-way text merge behind conflict copies
- sync.py        the sync engine: every write to a Notes row goes through it
- sync_routes.py `/v1/notes/sync/push|pull|stream`
- assets.py      `/v1/notes/assets/{sha256}`: image and file bytes on disk
- markdown.py    blocks <-> Markdown (Ada reads and writes Markdown)
- formula.py     the formula language of database properties
- query.py       view filters, sorts, relations and rollups
- search.py      full-text search and the backlinks index
- snapshots.py   whole-page snapshots (before the first edit after 10 quiet minutes) and restore
- service.py     what the REST API and MCP tools do (one implementation for both)
- routes.py      the REST API for Ada at `/v1/notes/…`
- mcp.py         Ada's `notes_*` tools on the shared `/mcp` server
"""

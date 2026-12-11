"""Calm Time: the time tracker.

Importing this package registers Calm Time's tables and rules with the
suite-wide sync engine (`calm_server.time.sync`): `models` registers the tables,
`service` registers the after-batch rule hook.
"""

from calm_server.time import models, service  # noqa: F401  (imported for their side effects)

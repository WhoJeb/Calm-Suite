#!/usr/bin/env bash
# Print a random 8-character pairing code from an unambiguous alphabet (no 0/O, 1/I/L).
set -euo pipefail
python3 -c 'import secrets; a="ABCDEFGHJKMNPQRSTUVWXYZ23456789"; print("".join(secrets.choice(a) for _ in range(8)))'

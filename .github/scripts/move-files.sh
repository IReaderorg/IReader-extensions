#!/bin/bash
set -euo pipefail

# The publish job runs in the fresh master checkout. Only stage indexed artifacts.
python3 -B scripts/assemble_catalog.py "$HOME/artifacts" "$PWD/repo"

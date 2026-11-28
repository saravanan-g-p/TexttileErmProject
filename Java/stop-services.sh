#!/usr/bin/env bash
cd "$(dirname "$0")"
for pid in logs/*.pid; do [ -f "$pid" ] && kill "$(cat "$pid")" 2>/dev/null; rm -f "$pid"; done
echo "Stopped."

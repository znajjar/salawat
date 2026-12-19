#!/bin/sh
set -eu

CONFIG_PATH="${SALAWAT_CONFIG_PATH:-/usr/share/nginx/html/config.js}"

ESCAPED_API_BASE_URL=$(
  API_BASE_URL="${API_BASE_URL:-}" awk 'BEGIN {
    v = ENVIRON["API_BASE_URL"];
    out = "";
    n = length(v);
    for (i = 1; i <= n; i++) {
      c = substr(v, i, 1);
      if (c == "\\") {
        out = out "\\\\";
      } else if (c == "\"") {
        out = out "\\\"";
      } else if (c == "\r" || c == "\n") {
        continue;
      } else {
        out = out c;
      }
    }
    printf "%s", out;
  }'
)

printf 'window.__SALAWAT_CONFIG__ = { apiBaseUrl: "%s" };\n' "$ESCAPED_API_BASE_URL" > "$CONFIG_PATH"

exec "$@"

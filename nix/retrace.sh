# Turns R8's short names in a crash report back into Zulix's own. RETRACE is the SDK's retrace, set by the flake.
# Usage: retrace <mapping.txt> [report.txt], with the report on standard input if it isn't given.
set -euo pipefail

mapping=${1:-}
report=${2:-}
# R8 writes the same id into its mapping and into every stack trace, so a mapping from another build shows.
if [ -f "$mapping" ] && [ -f "$report" ]; then
  mapping_id=$(sed -n 's/^# pg_map_id: //p;/^[^#]/q' "$mapping")
  report_id=$(grep -om1 'r8-map-id-[0-9a-f]*' "$report" | head -n 1 || true)
  if [ -n "$mapping_id" ] && [ -n "$report_id" ] && [ "$report_id" != "r8-map-id-$mapping_id" ]; then
    echo "This mapping is from another build, so the names below are wrong. The report is from:" >&2
    grep -m1 '^App: ' "$report" >&2 || true
  fi
fi
exec "$RETRACE" "$@"

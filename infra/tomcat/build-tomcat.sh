#!/usr/bin/env bash
# Builds everything Tomcat 11 needs into infra/tomcat/out:
#   master-data.war, purchase.war, inventory-sales.war, finance-reporting.war  (the four services)
#   ROOT.war                                                                   (web app with the POS screens)
# Needs JDK 25, Maven and Node.js with Angular/node_modules installed (npm ci).
#   ./build-tomcat.sh                 build all
#   ./build-tomcat.sh --skip-tests    skip the Java tests
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
out="$here/out"
tests=()
[ "${1:-}" = "--skip-tests" ] && tests=(-DskipTests -DskipITs)

rm -rf "$out" && mkdir -p "$out"

echo "== Services"
(cd "$repo/Java" && mvn -B -q -Ptomcat package "${tests[@]}")
for s in master-data purchase inventory-sales finance-reporting; do
  cp "$repo/Java/services/$s-service/target/$s.war" "$out/$s.war"
done

echo "== Web app"
(cd "$repo/Angular" && npx ng build shell && npx ng build pos)
root="$out/ROOT"
mkdir -p "$root/remotes/pos"
cp -R "$repo/Angular/dist/shell/browser/." "$root/"
cp -R "$repo/Angular/dist/pos/browser/." "$root/remotes/pos/"
cp -R "$here/root/." "$root/"
# The POS screens are served by the same Tomcat, so the manifest points at them on this host.
printf '{\n  "pos": "/remotes/pos/remoteEntry.json"\n}\n' > "$root/federation.manifest.json"
printf '{\n  "apiBaseUrl": "/api",\n  "environmentName": "Production"\n}\n' > "$root/config.json"
(cd "$root" && jar -cf "$out/ROOT.war" .)
rm -rf "$root"

echo "== Done: $out"
ls -1 "$out"

#!/usr/bin/env bash
# Starts the four ERP services on this machine (Linux or macOS). Logs go to Java/logs/<service>.log.
#   ./start-services.sh            build once, then start
#   ./start-services.sh --no-build start the jars built last time
# Settings come from $ERP_CONFIG_DIR/<service>.properties (default ~/erp-config). Stop with ./stop-services.sh.
set -euo pipefail
cd "$(dirname "$0")"
export ERP_CONFIG_DIR="${ERP_CONFIG_DIR:-$HOME/erp-config}"
[ -d "$ERP_CONFIG_DIR" ] || { echo "Config folder $ERP_CONFIG_DIR not found (see config-examples)"; exit 1; }
[ "${1:-}" = "--no-build" ] || mvn -B -q package -DskipTests -DskipITs
mkdir -p logs
for service in master-data-service purchase-service inventory-sales-service finance-reporting-service; do
  jar=$(ls services/$service/target/$service-*.jar | grep -v original | head -1)
  nohup java -jar "$jar" > "logs/$service.log" 2>&1 &
  echo $! > "logs/$service.pid"
  if [ "$service" = master-data-service ]; then
    for _ in $(seq 1 60); do
      curl -fs http://localhost:8081/actuator/health/readiness > /dev/null && break
      sleep 3
    done
  fi
done
echo "Started. Logs in $(pwd)/logs"

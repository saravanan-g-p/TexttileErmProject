# shellcheck shell=bash
# Sourced (not executed) by the official mysql image entrypoint when the data volume is first
# initialised, so docker_process_sql is available. Keep this file non-executable: an executable file is
# run in a subshell without the entrypoint's functions. It does not change shell options, because they
# would leak into the entrypoint; any failure exits, which aborts initialisation.
#
# Renders provision-service-schema.sql.tpl for each service. Passwords come from the environment and are
# never written to disk.

erp_template=/erp/provision-service-schema.sql.tpl
erp_safe='^[A-Za-z0-9_]+$'

erp_provision() {
  local schema="$1" prefix="$2"
  local migration_user="${schema}_migrator" runtime_user="${schema}_app"
  local migration_password_var="${prefix}_DB_MIGRATION_PASSWORD"
  local runtime_password_var="${prefix}_DB_RUNTIME_PASSWORD"
  local migration_password="${!migration_password_var:-}"
  local runtime_password="${!runtime_password_var:-}"
  local value

  [[ -r "$erp_template" ]] || { echo "provision: template $erp_template is missing" >&2; exit 1; }
  for value in "$schema" "$migration_user" "$runtime_user" "$migration_password" "$runtime_password"; do
    if [[ ! "$value" =~ $erp_safe ]]; then
      echo "provision: ${prefix} has an empty or unsafe value; passwords must be letters, digits or underscore" >&2
      exit 1
    fi
  done

  sed -e "s/\${schema}/${schema}/g" \
      -e "s/\${migration_user}/${migration_user}/g" \
      -e "s/\${runtime_user}/${runtime_user}/g" \
      -e "s/\${migration_password}/${migration_password}/g" \
      -e "s/\${runtime_password}/${runtime_password}/g" \
      "$erp_template" | docker_process_sql || { echo "provision: schema ${schema} failed" >&2; exit 1; }
  echo "provision: schema ${schema} ready (users ${migration_user}, ${runtime_user})"
}

erp_provision master_data       MASTER_DATA
erp_provision purchase          PURCHASE
erp_provision inventory_sales   INVENTORY_SALES
erp_provision finance_reporting FINANCE_REPORTING

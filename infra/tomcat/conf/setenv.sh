#!/bin/sh
# Copy to $CATALINA_BASE/bin/setenv.sh. Holds no secrets: passwords stay in the config folder.
# Folder with the four <service>.properties files and jwt-signing-key.json (outside the repository).
ERP_CONFIG_DIR=/opt/erp-config
# Four services share one JVM: give it room.
CATALINA_OPTS="$CATALINA_OPTS -Xms1g -Xmx3g -DERP_CONFIG_DIR=$ERP_CONFIG_DIR -Dfile.encoding=UTF-8"
export CATALINA_OPTS

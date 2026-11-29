@echo off
rem Copy to %CATALINA_BASE%\bin\setenv.bat. Holds no secrets: passwords stay in the config folder.
rem Folder with the four <service>.properties files and jwt-signing-key.json (outside the repository).
set "ERP_CONFIG_DIR=D:\erp-config"
set "CATALINA_OPTS=%CATALINA_OPTS% -Xms1g -Xmx3g -DERP_CONFIG_DIR=%ERP_CONFIG_DIR% -Dfile.encoding=UTF-8"

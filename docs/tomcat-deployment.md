# Deploy on Tomcat 11

The ERP runs in one Apache Tomcat 11 with JDK 25: four service WARs plus the web app. MySQL 8.4 stays on its
own server, set up as in [local-development.md](local-development.md) steps 2 and 3.

| WAR | Context | What it is |
| --- | --- | --- |
| `master-data.war` | `/master-data` | Sign-in, organisation, catalog, vendors |
| `purchase.war` | `/purchase` | Purchasing |
| `inventory-sales.war` | `/inventory-sales` | Stock, transfers, manufacturing, POS |
| `finance-reporting.war` | `/finance-reporting` | Vendor ledger, payments, vouchers, reports |
| `ROOT.war` | `/` | Web app, with the POS screens under `/remotes/pos` |

The browser only calls `/api/<service>/...`. A rewrite rule on the Tomcat host passes those calls to the
service's web app, so no separate web server or proxy is needed.

## 1. Build

From `infra/tomcat` (needs JDK 25, Maven, Node.js and `npm ci` already run in `Angular`):

```bash
./build-tomcat.sh            # Linux or macOS
.\build-tomcat.ps1           # Windows PowerShell
```

Add `--skip-tests` (or `-SkipTests`) to skip the Java tests. The five WARs land in `infra/tomcat/out`.
The services still build as runnable jars with a plain `mvn package`; `-Ptomcat` gives the WARs.

## 2. Prepare Tomcat (once)

1. Install Tomcat 11.0.x and JDK 25. Set `JAVA_HOME` for Tomcat.
2. Copy `infra/tomcat/conf/setenv.sh` (or `setenv.bat` on Windows) to `$CATALINA_BASE/bin/` and set
   `ERP_CONFIG_DIR` to the config folder. It holds no passwords.
3. In `$CATALINA_BASE/conf/server.xml`, inside `<Host name="localhost" ...>`, add the line from
   `infra/tomcat/conf/server-host-valve.xml`.
4. Copy `infra/tomcat/conf/rewrite.config` to `$CATALINA_BASE/conf/Catalina/localhost/rewrite.config`.
5. Remove the sample apps from `webapps` (`ROOT`, `docs`, `examples`, `manager`, `host-manager`) unless you
   need them; the ERP web app is the new `ROOT`.

## 3. Point the services at each other (once)

All four services now share one address, so add these lines to the config folder files. Replace
`erp.example.local:8080` with the address the services use to reach Tomcat (often `localhost:8080`).

`master-data-service.properties`:

```properties
ERP_AUTH_ISSUER=http://erp.example.local:8080/master-data/auth
ERP_OIDC_ISSUER_URI=http://erp.example.local:8080/master-data/auth
ERP_EVENTS_SUBSCRIBERS=http://erp.example.local:8080/purchase,http://erp.example.local:8080/inventory-sales,http://erp.example.local:8080/finance-reporting
```

`purchase-service.properties`:

```properties
ERP_OIDC_ISSUER_URI=http://erp.example.local:8080/master-data/auth
ERP_EVENTS_SUBSCRIBERS=http://erp.example.local:8080/master-data,http://erp.example.local:8080/inventory-sales,http://erp.example.local:8080/finance-reporting
```

`inventory-sales-service.properties`:

```properties
ERP_OIDC_ISSUER_URI=http://erp.example.local:8080/master-data/auth
ERP_EVENTS_SUBSCRIBERS=http://erp.example.local:8080/master-data,http://erp.example.local:8080/purchase,http://erp.example.local:8080/finance-reporting
```

`finance-reporting-service.properties`:

```properties
ERP_OIDC_ISSUER_URI=http://erp.example.local:8080/master-data/auth
ERP_EVENTS_SUBSCRIBERS=http://erp.example.local:8080/master-data,http://erp.example.local:8080/purchase,http://erp.example.local:8080/inventory-sales
```

Sign-ins made before the issuer changed stop working; users sign in again.

## 4. Deploy

1. Stop Tomcat.
2. Copy the five WARs from `infra/tomcat/out` to `$CATALINA_BASE/webapps/`, replacing the old ones.
3. Start Tomcat. Each service updates its own tables at start (Flyway); the first start takes a minute.
4. Check:

| Check | Expected |
| --- | --- |
| `http://<host>:8080/master-data/actuator/health` (same for the other three) | `{"status":"UP"}` |
| `http://<host>:8080/` | The sign-in page |

The environment name shown in the header comes from `config.json` in the web app (`Production` by
default). Edit `webapps/ROOT/config.json` after deploying to change it.

## Notes

- Logs: each service writes to Tomcat's `logs/catalina.out` (Windows: `catalina.<date>.log`).
- Memory: `setenv` gives the JVM 3 GB. Raise `-Xmx` if Tomcat logs `OutOfMemoryError`.
- HTTPS: terminate TLS in Tomcat (a `Connector` with a certificate) or in front of it. Then use `https://`
  addresses in the step 3 settings.
- Rolling back: stop Tomcat, put the previous WARs back, start it. Database changes are not rolled back, so
  keep a MySQL backup before each upgrade.

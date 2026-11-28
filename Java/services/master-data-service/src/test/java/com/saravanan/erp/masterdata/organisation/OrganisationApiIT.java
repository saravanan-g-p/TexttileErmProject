package com.saravanan.erp.masterdata.organisation;

import static com.saravanan.erp.masterdata.organisation.OrganisationPermissions.MANAGE_LEGAL_ENTITY;
import static com.saravanan.erp.masterdata.organisation.OrganisationPermissions.MANAGE_LOCATION;
import static com.saravanan.erp.masterdata.organisation.OrganisationPermissions.MANAGE_TAX_REGISTRATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The organisation API end to end: real HTTP, real token validation against a local OIDC issuer, and MySQL
 * 8.4 provisioned like production. Each test uses its own codes, so tests do not depend on each other.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganisationApiIT {

    private static final String SCHEMA = "master_data";
    private static final String BASE = "/api/master-data/v1";
    private static final int ER_TABLEACCESS_DENIED = 1142;
    private static final int ER_DUP_ENTRY = 1062;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final UUID admin = UUID.randomUUID();
    private final String adminToken = IDP.token(admin, MANAGE_LEGAL_ENTITY, MANAGE_TAX_REGISTRATION, MANAGE_LOCATION);

    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, SCHEMA);
        TestIdentityProvider.register(registry);
    }

    // ---------------------------------------------------------------- security

    @Test
    void rejectsMissingExpiredForeignAndWrongAudienceTokens() throws Exception {
        assertThat(send("GET", BASE + "/locations", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", BASE + "/locations", IDP.expiredToken(admin), null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", BASE + "/locations", IDP.tokenSignedByUnknownKey(admin), null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", BASE + "/locations", IDP.tokenForAudience(admin, "other-api"), null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", BASE + "/locations", IDP.tokenWithSubject("not-a-uuid"), null, null).statusCode()).isEqualTo(401);
        HttpResponse<String> missing = send("GET", BASE + "/locations", null, null, null);
        assertThat(missing.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(value -> assertThat(value).startsWith("Bearer"));
    }

    @Test
    void readsNeedAnyValidTokenButWritesNeedTheirPermission() throws Exception {
        String readOnly = IDP.token(UUID.randomUUID());
        assertThat(send("GET", BASE + "/locations", readOnly, null, null).statusCode()).isEqualTo(200);
        assertThat(send("GET", BASE + "/legal-entities", readOnly, null, null).statusCode()).isEqualTo(200);

        HttpResponse<String> denied = send("POST", BASE + "/legal-entities", readOnly, null, legalEntityBody(newCode("LE")));
        assertThat(denied.statusCode()).isEqualTo(403);

        String locationOnly = IDP.token(UUID.randomUUID(), MANAGE_LOCATION);
        assertThat(send("POST", BASE + "/legal-entities", locationOnly, null, legalEntityBody(newCode("LE"))).statusCode()).isEqualTo(403);
    }

    @Test
    void nonApiPathsStayDenied() throws Exception {
        assertThat(send("GET", "/actuator/env", adminToken, null, null).statusCode()).isIn(401, 403);
        assertThat(send("GET", "/internal/anything", adminToken, null, null).statusCode()).isIn(401, 403);
    }

    // ---------------------------------------------------------------- legal entities

    @Test
    void createsAndReadsALegalEntityWithAuditAndCreatorRecorded() throws Exception {
        String code = newCode("LE");
        HttpResponse<String> created = send("POST", BASE + "/legal-entities", adminToken, null, legalEntityBody(code));
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode body = JSON.readTree(created.body());
        assertThat(body.get("code").asString()).isEqualTo(code);
        assertThat(body.get("baseCurrency").asString()).isEqualTo("INR");
        assertThat(body.get("fyStartMonth").asInt()).isEqualTo(4);
        assertThat(body.get("active").asBoolean()).isTrue();
        assertThat(created.headers().firstValue("ETag")).hasValue("\"0\"");
        String id = body.get("id").asString();
        assertThat(created.headers().firstValue("Location")).hasValue(BASE + "/legal-entities/" + id);

        HttpResponse<String> read = send("GET", BASE + "/legal-entities/" + id, adminToken, null, null);
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(read.body()).get("legalName").asString()).isEqualTo("Saravanan Textiles " + code);

        assertThat(auditActions("legal_entity", id)).containsExactly("CREATE");
        assertThat(createdBy("legal_entity", id)).isEqualTo(admin);
    }

    @Test
    void refusesDuplicateLegalEntityCodeAndPan() throws Exception {
        String code = newCode("LE");
        String pan = newPan();
        assertThat(send("POST", BASE + "/legal-entities", adminToken, null, legalEntityBody(code, pan)).statusCode()).isEqualTo(201);

        HttpResponse<String> sameCode = send("POST", BASE + "/legal-entities", adminToken, null, legalEntityBody(code, newPan()));
        assertProblem(sameCode, 409, "CODE_TAKEN");
        HttpResponse<String> samePan = send("POST", BASE + "/legal-entities", adminToken, null, legalEntityBody(newCode("LE"), pan));
        assertProblem(samePan, 409, "PAN_TAKEN");
    }

    @Test
    void validatesLegalEntityFields() throws Exception {
        HttpResponse<String> response = send("POST", BASE + "/legal-entities", adminToken, null, Map.of(
                "code", "lower-case", "legalName", " ", "pan", "ABCDE1234", "fyStartMonth", 13));
        assertProblem(response, 400, "VALIDATION_FAILED");
        JsonNode errors = JSON.readTree(response.body()).get("errors");
        List<String> fields = new ArrayList<>();
        errors.forEach(error -> fields.add(error.get("field").asString()));
        assertThat(fields).containsExactly("code", "fyStartMonth", "legalName", "pan");

        assertProblem(send("POST", BASE + "/legal-entities", adminToken, null, "{not json"), 400, "MALFORMED_REQUEST");
    }

    @Test
    void updatesNeedTheCurrentETag() throws Exception {
        JsonNode entity = createLegalEntity();
        String path = BASE + "/legal-entities/" + entity.get("id").asString();
        Map<String, Object> rename = Map.of("legalName", "Renamed Textiles");

        assertProblem(send("PUT", path, adminToken, null, rename), 428, "PRECONDITION_REQUIRED");
        assertProblem(send("PUT", path, adminToken, "\"7\"", rename), 412, "VERSION_MISMATCH");
        assertProblem(send("PUT", path, adminToken, "W/\"0\"", rename), 412, "VERSION_MISMATCH");

        HttpResponse<String> renamed = send("PUT", path, adminToken, "\"0\"", rename);
        assertThat(renamed.statusCode()).isEqualTo(200);
        assertThat(renamed.headers().firstValue("ETag")).hasValue("\"1\"");
        assertThat(JSON.readTree(renamed.body()).get("legalName").asString()).isEqualTo("Renamed Textiles");

        // The same edit again with the old tag is a lost update and is refused.
        assertProblem(send("PUT", path, adminToken, "\"0\"", Map.of("legalName", "Other")), 412, "VERSION_MISMATCH");
        assertThat(auditActions("legal_entity", entity.get("id").asString())).containsExactly("CREATE", "UPDATE");
    }

    @Test
    void legalEntityWithActiveLocationsCannotBeDeactivated() throws Exception {
        JsonNode entity = createLegalEntity();
        String entityPath = BASE + "/legal-entities/" + entity.get("id").asString();
        JsonNode site = createSite(entity, newCode("BR"), "BRANCH", true, null);

        assertProblem(send("POST", entityPath + ":deactivate", adminToken, "\"0\"", null), 409, "HAS_ACTIVE_LOCATIONS");

        deactivateSite(site);
        HttpResponse<String> deactivated = send("POST", entityPath + ":deactivate", adminToken, "\"0\"", null);
        assertThat(deactivated.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(deactivated.body()).get("active").asBoolean()).isFalse();

        // No new locations or registrations under an inactive entity, and no reactivated site either.
        assertProblem(send("POST", BASE + "/locations", adminToken, null, siteBody(entity, newCode("BR"), "BRANCH", true, null)),
                409, "LEGAL_ENTITY_INACTIVE");
        assertProblem(send("POST", BASE + "/tax-registrations", adminToken, null, registrationBody(entity, newGstin(), "33")),
                409, "LEGAL_ENTITY_INACTIVE");
        JsonNode current = get(BASE + "/locations/" + site.get("id").asString());
        assertProblem(send("POST", BASE + "/locations/" + site.get("id").asString() + ":activate", adminToken,
                etag(current), null), 409, "LEGAL_ENTITY_INACTIVE");
    }

    // ---------------------------------------------------------------- tax registrations [UNRESOLVED-GST]

    @Test
    void storesTaxRegistrationsWithoutApplyingGstRules() throws Exception {
        JsonNode entity = createLegalEntity();
        // A GSTIN whose state prefix differs from its state code is accepted: that rule waits for the CA.
        String gstin = "29" + newGstin().substring(2);
        HttpResponse<String> created = send("POST", BASE + "/tax-registrations", adminToken, null,
                registrationBody(entity, gstin, "33"));
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode registration = JSON.readTree(created.body());
        assertThat(registration.get("gstin").asString()).isEqualTo(gstin);
        assertThat(registration.get("registrationType").isNull()).isTrue();

        assertProblem(send("POST", BASE + "/tax-registrations", adminToken, null, registrationBody(entity, gstin, "33")),
                409, "GSTIN_TAKEN");
        assertProblem(send("POST", BASE + "/tax-registrations", adminToken, null,
                registrationBody(entity, "SHORT", "33")), 400, "VALIDATION_FAILED");

        String path = BASE + "/tax-registrations/" + registration.get("id").asString();
        HttpResponse<String> updated = send("PUT", path, adminToken, "\"0\"",
                Map.of("registrationType", "REGULAR", "effectiveTo", "2027-03-31"));
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(updated.body()).get("effectiveTo").asString()).isEqualTo("2027-03-31");
        assertProblem(send("PUT", path, adminToken, "\"1\"", Map.of("effectiveTo", "2020-01-01")), 422, "INVALID_PERIOD");

        HttpResponse<String> listed = send("GET", BASE + "/tax-registrations?legalEntityId=" + entity.get("id").asString(),
                adminToken, null, null);
        assertThat(JSON.readTree(listed.body()).size()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- locations

    @Test
    void stockHoldingSiteGetsItsThreeSubLocationsAuditRowsAndEventsInOneGo() throws Exception {
        JsonNode entity = createLegalEntity();
        String code = newCode("BR");
        JsonNode site = createSite(entity, code, "BRANCH", true, null);

        assertThat(site.get("parentLocationId")).isNull();
        assertThat(site.get("address").get("pincode").asString()).isEqualTo("600017");
        List<String> subCodes = new ArrayList<>();
        site.get("subLocations").forEach(sub -> {
            subCodes.add(sub.get("code").asString());
            assertThat(sub.get("parentLocationId").asString()).isEqualTo(site.get("id").asString());
            assertThat(sub.get("stockHolding").asBoolean()).isTrue();
            assertThat(sub.get("legalEntityId").asString()).isEqualTo(entity.get("id").asString());
            assertThat(sub.get("address")).isNull();
        });
        assertThat(subCodes).containsExactly("DAMAGED-" + code, "QUARANTINE-" + code, "TRANSIT-" + code);

        List<String> ids = new ArrayList<>();
        ids.add(site.get("id").asString());
        site.get("subLocations").forEach(sub -> ids.add(sub.get("id").asString()));
        for (String id : ids) {
            assertThat(auditActions("location", id)).containsExactly("CREATE");
        }
        List<JsonNode> events = locationEvents(site.get("id").asString());
        assertThat(events).hasSize(4);
        assertThat(events).allSatisfy(event -> {
            assertThat(event.get("eventType").asString()).isEqualTo("org.location.changed");
            assertThat(event.get("eventVersion").asInt()).isEqualTo(1);
            assertThat(event.get("producer").asString()).isEqualTo("master-data-service");
            assertThat(event.get("data").get("siteLocationId").asString()).isEqualTo(site.get("id").asString());
            assertThat(event.get("data").get("version").asInt()).isZero();
        });

        JsonNode read = get(BASE + "/locations/" + site.get("id").asString());
        assertThat(read.get("subLocations").size()).isEqualTo(3);
    }

    @Test
    void headOfficeThatHoldsNoStockGetsNoSubLocations() throws Exception {
        JsonNode site = createSite(createLegalEntity(), newCode("HO"), "HEAD_OFFICE", false, null);
        assertThat(site.get("subLocations").size()).isZero();
        assertThat(locationEvents(site.get("id").asString())).hasSize(1);
    }

    @Test
    void subLocationTypesCannotBeCreatedOrChangedDirectly() throws Exception {
        JsonNode entity = createLegalEntity();
        assertProblem(send("POST", BASE + "/locations", adminToken, null, siteBody(entity, newCode("TR"), "IN_TRANSIT", true, null)),
                422, "LOCATION_TYPE_NOT_CREATABLE");

        JsonNode site = createSite(entity, newCode("WH"), "WAREHOUSE", true, null);
        JsonNode sub = site.get("subLocations").get(0);
        String subPath = BASE + "/locations/" + sub.get("id").asString();
        assertProblem(send("PUT", subPath, adminToken, "\"0\"", updateBody("Renamed", null, "33", true)), 409, "SUB_LOCATION_READ_ONLY");
        assertProblem(send("POST", subPath + ":deactivate", adminToken, "\"0\"", null), 409, "SUB_LOCATION_READ_ONLY");

        JsonNode readSub = get(subPath);
        assertThat(readSub.get("subLocations")).isNull();
    }

    @Test
    void refusesDuplicateCodesIncludingDerivedSubLocationCodes() throws Exception {
        JsonNode entity = createLegalEntity();
        String code = newCode("BR");
        createSite(entity, code, "BRANCH", true, null);
        assertProblem(send("POST", BASE + "/locations", adminToken, null, siteBody(entity, code, "BRANCH", false, null)),
                409, "CODE_TAKEN");

        // A new site whose own code is free but whose derived sub-location code is already a site code.
        String base = "Q" + Long.toString(ThreadLocalRandom.current().nextLong(36L * 36 * 36 * 36 * 36), 36).toUpperCase(Locale.ROOT);
        createSite(entity, "TRANSIT-" + base, "HEAD_OFFICE", false, null);
        HttpResponse<String> clash = send("POST", BASE + "/locations", adminToken, null, siteBody(entity, base, "BRANCH", true, null));
        assertProblem(clash, 409, "CODE_TAKEN");
        assertThat(JSON.readTree(clash.body()).get("detail").asString()).contains("TRANSIT-" + base);
        assertThat(countRows("SELECT COUNT(*) FROM location WHERE code = ?", base)).isZero();
    }

    @Test
    void parallelCreatesOfTheSameCodeLetExactlyOneWin() throws Exception {
        JsonNode entity = createLegalEntity();
        String code = newCode("PX");
        int attempts = 6;
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            calls.add(() -> {
                start.await();
                return send("POST", BASE + "/locations", adminToken, null, siteBody(entity, code, "BRANCH", true, null)).statusCode();
            });
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(attempts)) {
            List<Future<Integer>> futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
        }
        assertThat(statuses).containsOnly(201, 409);
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(countRows("SELECT COUNT(*) FROM location WHERE code = ? OR code LIKE ?", code, "%-" + code)).isEqualTo(4);
    }

    @Test
    void taxRegistrationMustBelongToTheSitesLegalEntity() throws Exception {
        JsonNode entity = createLegalEntity();
        JsonNode other = createLegalEntity();
        JsonNode foreignRegistration = createRegistration(other);
        assertProblem(send("POST", BASE + "/locations", adminToken, null,
                siteBody(entity, newCode("BR"), "BRANCH", true, foreignRegistration.get("id").asString())),
                422, "TAX_REGISTRATION_ENTITY_MISMATCH");
        assertProblem(send("POST", BASE + "/locations", adminToken, null,
                siteBody(entity, newCode("BR"), "BRANCH", true, UUID.randomUUID().toString())),
                422, "TAX_REGISTRATION_NOT_FOUND");
        assertProblem(send("POST", BASE + "/locations", adminToken, null,
                siteBody(Map.of("id", UUID.randomUUID().toString()), newCode("BR"), "BRANCH", true, null)),
                422, "LEGAL_ENTITY_NOT_FOUND");
    }

    @Test
    void siteEditsFlowToItsSubLocationsWithEventsForEachChangedRow() throws Exception {
        JsonNode entity = createLegalEntity();
        JsonNode registration = createRegistration(entity);
        JsonNode site = createSite(entity, newCode("BR"), "BRANCH", true, null);
        String path = BASE + "/locations/" + site.get("id").asString();

        HttpResponse<String> updated = send("PUT", path, adminToken, "\"0\"",
                updateBody("Anna Nagar Branch", registration.get("id").asString(), "34", true));
        assertThat(updated.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(updated.body());
        assertThat(body.get("version").asInt()).isEqualTo(1);
        assertThat(body.get("stateCode").asString()).isEqualTo("34");
        body.get("subLocations").forEach(sub -> {
            assertThat(sub.get("taxRegistrationId").asString()).isEqualTo(registration.get("id").asString());
            assertThat(sub.get("stateCode").asString()).isEqualTo("34");
            assertThat(sub.get("name").asString()).startsWith("Anna Nagar Branch - ");
            assertThat(sub.get("version").asInt()).isEqualTo(1);
        });
        assertThat(locationEvents(site.get("id").asString())).hasSize(8);
        assertThat(auditActions("location", site.get("id").asString())).containsExactly("CREATE", "UPDATE");

        // An edit that changes nothing writes nothing and keeps the version.
        HttpResponse<String> unchanged = send("PUT", path, adminToken, "\"1\"",
                updateBody("Anna Nagar Branch", registration.get("id").asString(), "34", true));
        assertThat(unchanged.headers().firstValue("ETag")).hasValue("\"1\"");
        assertThat(locationEvents(site.get("id").asString())).hasSize(8);
    }

    @Test
    void stockHoldingCanBeAddedButNeverRemoved() throws Exception {
        JsonNode entity = createLegalEntity();
        JsonNode office = createSite(entity, newCode("HO"), "HEAD_OFFICE", false, null);
        String path = BASE + "/locations/" + office.get("id").asString();

        HttpResponse<String> nowHoldsStock = send("PUT", path, adminToken, "\"0\"", updateBody("Head office", null, "33", true));
        assertThat(nowHoldsStock.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(nowHoldsStock.body()).get("subLocations").size()).isEqualTo(3);

        assertProblem(send("PUT", path, adminToken, "\"1\"", updateBody("Head office", null, "33", false)),
                409, "STOCK_HOLDING_CANNOT_BE_REMOVED");
    }

    @Test
    void deactivatingASiteTakesItsSubLocationsWithItAndActivationBringsThemBack() throws Exception {
        JsonNode site = createSite(createLegalEntity(), newCode("BR"), "BRANCH", true, null);
        String path = BASE + "/locations/" + site.get("id").asString();

        JsonNode inactive = JSON.readTree(send("POST", path + ":deactivate", adminToken, "\"0\"", null).body());
        assertThat(inactive.get("active").asBoolean()).isFalse();
        inactive.get("subLocations").forEach(sub -> assertThat(sub.get("active").asBoolean()).isFalse());

        // Deactivating again is a no-op that keeps the version.
        HttpResponse<String> again = send("POST", path + ":deactivate", adminToken, "\"1\"", null);
        assertThat(again.headers().firstValue("ETag")).hasValue("\"1\"");

        JsonNode active = JSON.readTree(send("POST", path + ":activate", adminToken, "\"1\"", null).body());
        assertThat(active.get("active").asBoolean()).isTrue();
        active.get("subLocations").forEach(sub -> assertThat(sub.get("active").asBoolean()).isTrue());
        assertThat(auditActions("location", site.get("id").asString())).containsExactly("CREATE", "DEACTIVATE", "ACTIVATE");
    }

    @Test
    void listsWithFiltersPagingAndSorting() throws Exception {
        JsonNode entity = createLegalEntity();
        String prefix = "Z" + Integer.toString(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999), 36).toUpperCase(Locale.ROOT);
        createSite(entity, prefix + "-B", "BRANCH", true, null);
        createSite(entity, prefix + "-A", "WAREHOUSE", true, null);
        createSite(entity, prefix + "-C", "HEAD_OFFICE", false, null);
        String entityId = entity.get("id").asString();

        JsonNode sites = get(BASE + "/locations?legalEntityId=" + entityId + "&q=" + prefix + "&size=2");
        assertThat(sites.get("totalItems").asLong()).isEqualTo(3);
        assertThat(sites.get("totalPages").asInt()).isEqualTo(2);
        assertThat(codes(sites)).containsExactly(prefix + "-A", prefix + "-B");
        assertThat(codes(get(BASE + "/locations?legalEntityId=" + entityId + "&q=" + prefix + "&size=2&page=1")))
                .containsExactly(prefix + "-C");

        JsonNode transit = get(BASE + "/locations?legalEntityId=" + entityId + "&type=IN_TRANSIT");
        assertThat(codes(transit)).containsExactly("TRANSIT-" + prefix + "-A", "TRANSIT-" + prefix + "-B");

        JsonNode all = get(BASE + "/locations?legalEntityId=" + entityId + "&size=200");
        assertThat(all.get("totalItems").asLong()).isEqualTo(9);

        // Lower-case search still finds codes; LIKE wildcards in the query are literal.
        assertThat(get(BASE + "/locations?legalEntityId=" + entityId + "&q=" + prefix.toLowerCase(Locale.ROOT)).get("totalItems").asLong())
                .isEqualTo(3);
        assertThat(get(BASE + "/locations?legalEntityId=" + entityId + "&q=%25").get("totalItems").asLong()).isZero();

        assertProblem(send("GET", BASE + "/locations?size=201", adminToken, null, null), 400, "VALIDATION_FAILED");
        assertProblem(send("GET", BASE + "/locations?size=0", adminToken, null, null), 400, "VALIDATION_FAILED");
        assertProblem(send("GET", BASE + "/locations?type=SHOP", adminToken, null, null), 400, "VALIDATION_FAILED");
        assertProblem(send("GET", BASE + "/locations/" + UUID.randomUUID(), adminToken, null, null), 404, "LOCATION_NOT_FOUND");
    }

    // ---------------------------------------------------------------- database guarantees

    @Test
    void databaseAllowsOnlyOneActiveSubLocationOfEachTypePerSite() throws Exception {
        JsonNode site = createSite(createLegalEntity(), newCode("BR"), "BRANCH", true, null);
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement insert = connection.prepareStatement("""
                     INSERT INTO location (id, code, name, location_type, parent_location_id, legal_entity_id, state_code,
                                           is_stock_holding, is_active, created_at, created_by, updated_at, updated_by, version)
                     SELECT UUID_TO_BIN(UUID()), CONCAT('X', LEFT(code, 30)), name, location_type, parent_location_id,
                            legal_entity_id, state_code, TRUE, TRUE, created_at, created_by, updated_at, updated_by, 0
                     FROM location WHERE parent_location_id = UUID_TO_BIN(?) AND location_type = 'IN_TRANSIT'
                     """)) {
            insert.setString(1, site.get("id").asString());
            assertThatThrownBy(insert::executeUpdate).isInstanceOfSatisfying(SQLException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ER_DUP_ENTRY));
        }
    }

    @Test
    void runtimeUserCannotDeleteOrganisationRows() throws Exception {
        createSite(createLegalEntity(), newCode("BR"), "BRANCH", true, null);
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA)) {
            for (String table : List.of("location", "tax_registration", "legal_entity")) {
                assertThatThrownBy(() -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.executeUpdate("DELETE FROM " + table);
                    }
                }).as(table).isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ER_TABLEACCESS_DENIED));
                assertThatThrownBy(() -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.executeUpdate("ALTER TABLE " + table + " ADD COLUMN x INT");
                    }
                }).as(table).isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ER_TABLEACCESS_DENIED));
            }
        }
    }

    @Test
    void organisationMigrationIsRecorded() throws Exception {
        assertThat(countRows("SELECT COUNT(*) FROM flyway_schema_history WHERE version = ? AND success = 1", "2")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode createLegalEntity() throws Exception {
        HttpResponse<String> response = send("POST", BASE + "/legal-entities", adminToken, null, legalEntityBody(newCode("LE")));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private JsonNode createRegistration(JsonNode entity) throws Exception {
        HttpResponse<String> response = send("POST", BASE + "/tax-registrations", adminToken, null,
                registrationBody(entity, newGstin(), "33"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private JsonNode createSite(JsonNode entity, String code, String type, boolean stockHolding, String taxRegistrationId)
            throws Exception {
        HttpResponse<String> response = send("POST", BASE + "/locations", adminToken, null,
                siteBody(entity, code, type, stockHolding, taxRegistrationId));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private void deactivateSite(JsonNode site) throws Exception {
        JsonNode current = get(BASE + "/locations/" + site.get("id").asString());
        HttpResponse<String> response = send("POST", BASE + "/locations/" + site.get("id").asString() + ":deactivate",
                adminToken, etag(current), null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private JsonNode get(String path) throws Exception {
        HttpResponse<String> response = send("GET", path, adminToken, null, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static String etag(JsonNode resource) {
        return "\"" + resource.get("version").asInt() + "\"";
    }

    private static Map<String, Object> legalEntityBody(String code) {
        return legalEntityBody(code, newPan());
    }

    private static Map<String, Object> legalEntityBody(String code, String pan) {
        return Map.of("code", code, "legalName", "Saravanan Textiles " + code, "pan", pan, "fyStartMonth", 4);
    }

    private static Map<String, Object> registrationBody(JsonNode entity, String gstin, String stateCode) {
        return Map.of("legalEntityId", entity.get("id").asString(), "gstin", gstin, "stateCode", stateCode,
                "effectiveFrom", "2026-04-01");
    }

    private static Map<String, Object> siteBody(Object entity, String code, String type, boolean stockHolding,
                                                String taxRegistrationId) {
        String entityId = entity instanceof JsonNode node ? node.get("id").asString() : ((Map<?, ?>) entity).get("id").toString();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "Site " + code);
        body.put("locationType", type);
        body.put("legalEntityId", entityId);
        body.put("taxRegistrationId", taxRegistrationId);
        body.put("stateCode", "33");
        body.put("address", Map.of("line1", "12 Usman Road", "city", "Chennai", "pincode", "600017"));
        body.put("stockHolding", stockHolding);
        return body;
    }

    private static Map<String, Object> updateBody(String name, String taxRegistrationId, String stateCode, boolean stockHolding) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("taxRegistrationId", taxRegistrationId);
        body.put("stateCode", stateCode);
        body.put("address", Map.of("line1", "12 Usman Road", "line2", "T. Nagar", "city", "Chennai", "pincode", "600017"));
        body.put("stockHolding", stockHolding);
        return body;
    }

    private static List<String> codes(JsonNode page) {
        List<String> codes = new ArrayList<>();
        page.get("items").forEach(item -> codes.add(item.get("code").asString()));
        return codes;
    }

    private static String newCode(String prefix) {
        return prefix + "-" + Long.toString(ThreadLocalRandom.current().nextLong(36L * 36 * 36 * 36 * 36 * 36), 36).toUpperCase(Locale.ROOT);
    }

    private static String newPan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder pan = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            pan.append((char) ('A' + random.nextInt(26)));
        }
        pan.append(String.format(Locale.ROOT, "%04d", random.nextInt(10_000)));
        return pan.append((char) ('A' + random.nextInt(26))).toString();
    }

    private static String newGstin() {
        return "33" + newPan() + "1Z" + (char) ('A' + ThreadLocalRandom.current().nextInt(26));
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }

    private HttpResponse<String> send(String method, String path, String token, String ifMatch, Object body) throws Exception {
        String port = environment.getRequiredProperty("local.server.port");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            String json = body instanceof String text ? text : JSON.writeValueAsString(body);
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> auditActions(String entityType, String entityId) throws SQLException {
        List<String> actions = new ArrayList<>();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(
                     "SELECT action FROM audit_log WHERE entity_type = ? AND entity_id = UUID_TO_BIN(?) ORDER BY id")) {
            query.setString(1, entityType);
            query.setString(2, entityId);
            try (ResultSet rs = query.executeQuery()) {
                while (rs.next()) {
                    actions.add(rs.getString(1));
                }
            }
        }
        return actions;
    }

    private static UUID createdBy(String table, String id) throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(
                     "SELECT BIN_TO_UUID(created_by) FROM " + table + " WHERE id = UUID_TO_BIN(?)")) {
            query.setString(1, id);
            try (ResultSet rs = query.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return UUID.fromString(rs.getString(1));
            }
        }
    }

    /** Outbox envelopes for a site and its sub-locations, oldest first. */
    private static List<JsonNode> locationEvents(String siteId) throws SQLException {
        List<JsonNode> events = new ArrayList<>();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(
                     "SELECT payload FROM outbox_event WHERE aggregate_type = 'location' AND partition_key = ? ORDER BY created_at, id")) {
            query.setString(1, siteId);
            try (ResultSet rs = query.executeQuery()) {
                while (rs.next()) {
                    events.add(JSON.readTree(rs.getString(1)));
                }
            }
        }
        return events;
    }

    private static long countRows(String sql, String... params) throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                query.setString(i + 1, params[i]);
            }
            try (ResultSet rs = query.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}

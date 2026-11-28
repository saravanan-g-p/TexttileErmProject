package com.saravanan.erp.masterdata.organisation.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LocationTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-11-28T10:15:30.123456789Z");
    private static final Address ADDRESS = new Address("12 Usman Road", null, "Chennai", "600017");

    @Test
    void subLocationCodesFollowThePhase3Pattern() {
        assertThat(LocationType.IN_TRANSIT.subLocationCode("BR-01")).isEqualTo("TRANSIT-BR-01");
        assertThat(LocationType.QUARANTINE.subLocationCode("BR-01")).isEqualTo("QUARANTINE-BR-01");
        assertThat(LocationType.DAMAGED.subLocationCode("BR-01")).isEqualTo("DAMAGED-BR-01");
        assertThatThrownBy(() -> LocationType.BRANCH.subLocationCode("BR-01")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void longestSiteCodeStillFitsTheCodeColumn() {
        String longest = "A".repeat(20);
        for (LocationType type : LocationType.SUB_LOCATION_TYPES) {
            assertThat(type.subLocationCode(longest).length()).isLessThanOrEqualTo(32);
        }
    }

    @Test
    void onlyFourTypesAreSites() {
        assertThat(List.of(LocationType.values()).stream().filter(LocationType::isSite))
                .containsExactly(LocationType.HEAD_OFFICE, LocationType.WAREHOUSE, LocationType.BRANCH, LocationType.MANUFACTURING);
        assertThat(LocationType.SUB_LOCATION_TYPES).noneMatch(LocationType::isSite);
    }

    @Test
    void subLocationCopiesItsSitesScopeAndAlwaysHoldsStock() {
        UUID registration = UUID.randomUUID();
        Location site = site(registration, true);
        Location transit = site.newSubLocation(UUID.randomUUID(), LocationType.IN_TRANSIT, ACTOR, NOW);

        assertThat(transit.getParentLocationId()).isEqualTo(site.getId());
        assertThat(transit.getSiteId()).isEqualTo(site.getId());
        assertThat(transit.getLegalEntityId()).isEqualTo(site.getLegalEntityId());
        assertThat(transit.getTaxRegistrationId()).isEqualTo(registration);
        assertThat(transit.getStateCode()).isEqualTo("33");
        assertThat(transit.isStockHolding()).isTrue();
        assertThat(transit.getAddress()).isNull();
        assertThat(transit.getName()).isEqualTo("Anna Nagar - In transit");
        assertThat(transit.getCreatedAt()).isEqualTo(Instant.parse("2026-11-28T10:15:30.123456Z"));
    }

    @Test
    void subLocationsHangOffSitesOnly() {
        Location site = site(null, true);
        Location quarantine = site.newSubLocation(UUID.randomUUID(), LocationType.QUARANTINE, ACTOR, NOW);
        assertThatThrownBy(() -> quarantine.newSubLocation(UUID.randomUUID(), LocationType.DAMAGED, ACTOR, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> site.newSubLocation(UUID.randomUUID(), LocationType.BRANCH, ACTOR, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> quarantine.editSite("x", ADDRESS, "33", null, true, ACTOR, NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> quarantine.setSiteActive(false, ACTOR, NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void editThatChangesNothingLeavesTheRowUntouched() {
        Location site = site(null, true);
        Instant later = NOW.plusSeconds(60);
        assertThat(site.editSite("Anna Nagar", ADDRESS, "33", null, true, UUID.randomUUID(), later)).isFalse();
        assertThat(site.getUpdatedAt()).isEqualTo(site.getCreatedAt());

        assertThat(site.editSite("Anna Nagar West", ADDRESS, "33", null, true, ACTOR, later)).isTrue();
        assertThat(site.getUpdatedAt()).isEqualTo(later.truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void stockHoldingCannotBeTurnedOff() {
        Location site = site(null, true);
        assertThatThrownBy(() -> site.editSite("Anna Nagar", ADDRESS, "33", null, false, ACTOR, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void subLocationFollowsSiteChangesAndStatus() {
        Location site = site(null, true);
        Location damaged = site.newSubLocation(UUID.randomUUID(), LocationType.DAMAGED, ACTOR, NOW);
        UUID registration = UUID.randomUUID();
        site.editSite("Velachery", ADDRESS, "34", registration, true, ACTOR, NOW);
        site.setSiteActive(false, ACTOR, NOW);

        assertThat(damaged.followSite(site, ACTOR, NOW)).isTrue();
        assertThat(damaged.getTaxRegistrationId()).isEqualTo(registration);
        assertThat(damaged.getStateCode()).isEqualTo("34");
        assertThat(damaged.isActive()).isFalse();
        assertThat(damaged.getName()).isEqualTo("Velachery - Damaged");
        assertThat(damaged.followSite(site, ACTOR, NOW)).isFalse();

        Location otherSite = site(null, true);
        assertThatThrownBy(() -> damaged.followSite(otherSite, ACTOR, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void longSiteNamesAreShortenedToFitSubLocationNames() {
        Location site = Location.site(UUID.randomUUID(), "BR-02", "N".repeat(120), LocationType.BRANCH, UUID.randomUUID(),
                null, "33", ADDRESS, true, ACTOR, NOW);
        Location quarantine = site.newSubLocation(UUID.randomUUID(), LocationType.QUARANTINE, ACTOR, NOW);
        assertThat(quarantine.getName()).hasSize(120).endsWith(" - Quarantine");
    }

    @Test
    void addressIsNormalisedForComparison() {
        Address messy = new Address("  12 Usman Road ", " ", " Chennai", "600017");
        assertThat(messy.normalised()).isEqualTo(ADDRESS);
    }

    private static Location site(UUID taxRegistrationId, boolean stockHolding) {
        return Location.site(UUID.randomUUID(), "BR-01", "Anna Nagar", LocationType.BRANCH, UUID.randomUUID(),
                taxRegistrationId, "33", ADDRESS, stockHolding, ACTOR, NOW);
    }
}

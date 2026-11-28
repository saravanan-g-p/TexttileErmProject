package com.saravanan.erp.masterdata.organisation.location;

import static com.saravanan.erp.masterdata.organisation.OrganisationPermissions.MANAGE_LOCATION;

import com.saravanan.erp.masterdata.organisation.location.LocationDtos.CreateLocationRequest;
import com.saravanan.erp.masterdata.organisation.location.LocationDtos.LocationPage;
import com.saravanan.erp.masterdata.organisation.location.LocationDtos.LocationResponse;
import com.saravanan.erp.masterdata.organisation.location.LocationDtos.UpdateLocationRequest;
import com.saravanan.erp.masterdata.organisation.location.LocationService.LocationFilter;
import com.saravanan.erp.masterdata.organisation.location.LocationService.LocationTree;
import com.saravanan.erp.masterdata.organisation.location.LocationService.SiteDetails;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/master-data/v1/locations")
public class LocationController {

    public static final int MAX_PAGE_SIZE = 200;

    private final LocationService service;

    public LocationController(LocationService service) {
        this.service = service;
    }

    @GetMapping
    public LocationPage search(@RequestParam(required = false) LocationType type,
                               @RequestParam(required = false) Boolean active,
                               @RequestParam(required = false) UUID legalEntityId,
                               @RequestParam(required = false) UUID parentId,
                               @RequestParam(required = false) @Size(max = 50) String q,
                               @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                               @RequestParam(defaultValue = "50") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return LocationPage.of(service.search(new LocationFilter(type, active, legalEntityId, parentId, q), page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<LocationResponse> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MANAGE_LOCATION + "')")
    public ResponseEntity<LocationResponse> create(@Valid @RequestBody CreateLocationRequest request) {
        LocationTree tree = service.create(request.code(), new SiteDetails(request.name(), request.locationType(),
                request.legalEntityId(), request.taxRegistrationId(), request.stateCode(), request.address(),
                request.stockHolding()), CurrentActor.id());
        return ResponseEntity.created(URI.create("/api/master-data/v1/locations/" + tree.location().getId()))
                .eTag(EntityTags.of(tree.location().getVersion()))
                .body(LocationResponse.of(tree.location(), tree.subLocations()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_LOCATION + "')")
    public ResponseEntity<LocationResponse> update(@PathVariable UUID id,
                                                   @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                   @Valid @RequestBody UpdateLocationRequest request) {
        LocationTree current = service.get(id);
        SiteDetails details = new SiteDetails(request.name(), current.location().getLocationType(),
                current.location().getLegalEntityId(), request.taxRegistrationId(), request.stateCode(),
                request.address(), request.stockHolding());
        return ok(service.update(id, ifMatch, details, CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_LOCATION + "')")
    public ResponseEntity<LocationResponse> deactivate(@PathVariable UUID id,
                                                       @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.deactivate(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_LOCATION + "')")
    public ResponseEntity<LocationResponse> activate(@PathVariable UUID id,
                                                     @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.activate(id, ifMatch, CurrentActor.id()));
    }

    private static ResponseEntity<LocationResponse> ok(LocationTree tree) {
        return ResponseEntity.ok()
                .eTag(EntityTags.of(tree.location().getVersion()))
                .body(LocationResponse.of(tree.location(), tree.location().isSite() ? tree.subLocations() : null));
    }
}

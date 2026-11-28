package com.saravanan.erp.masterdata.partner;

import static com.saravanan.erp.platform.security.PermissionCatalog.VENDOR_MANAGE;

import com.saravanan.erp.masterdata.organisation.OrganisationRules;
import com.saravanan.erp.masterdata.organisation.location.Address;
import com.saravanan.erp.masterdata.partner.VendorService.Vendor;
import com.saravanan.erp.masterdata.partner.VendorService.VendorDetails;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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
@RequestMapping("/api/master-data/v1/vendors")
public class VendorController {

    private final VendorService service;

    public VendorController(VendorService service) {
        this.service = service;
    }

    public record VendorRequest(
            @NotNull @Pattern(regexp = OrganisationRules.CODE_PATTERN, message = "must be 1 to 20 upper-case letters, digits or hyphens") String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 120) String contactPerson,
            @Pattern(regexp = "[0-9+ -]{6,20}", message = "must be a phone number") String phone,
            @Email @Size(max = 120) String email,
            @Pattern(regexp = "[0-9A-Z]{15}", message = "must be 15 letters or digits") String gstin,
            @Pattern(regexp = "[A-Z]{5}[0-9]{4}[A-Z]", message = "must be a PAN such as ABCDE1234F") String pan,
            @NotNull @Pattern(regexp = OrganisationRules.STATE_CODE_PATTERN, message = "must be a two-digit state code") String stateCode,
            @NotNull @Valid Address address,
            @NotNull @Min(0) @Max(365) Integer paymentTermsDays) {

        VendorDetails details() {
            return new VendorDetails(name.strip(), blank(contactPerson), blank(phone), blank(email), blank(gstin), blank(pan),
                    stateCode, address.normalised(), paymentTermsDays);
        }
    }

    @GetMapping
    public PageResponse<Vendor> search(@RequestParam(required = false) @Size(max = 50) String q,
                                       @RequestParam(required = false) Boolean active,
                                       @RequestParam(defaultValue = "0") @Min(0) int page,
                                       @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return service.search(q, active, page, size);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Vendor> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + VENDOR_MANAGE + "')")
    public ResponseEntity<Vendor> create(@Valid @RequestBody VendorRequest request) {
        Vendor vendor = service.create(request.code(), request.details(), CurrentActor.id());
        return ResponseEntity.created(URI.create("/api/master-data/v1/vendors/" + vendor.id()))
                .eTag(EntityTags.of(vendor.version())).body(vendor);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + VENDOR_MANAGE + "')")
    public ResponseEntity<Vendor> update(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                         @Valid @RequestBody VendorRequest request) {
        return ok(service.update(id, ifMatch, request.code(), request.details(), CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + VENDOR_MANAGE + "')")
    public ResponseEntity<Vendor> deactivate(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.setActive(id, ifMatch, false, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + VENDOR_MANAGE + "')")
    public ResponseEntity<Vendor> activate(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.setActive(id, ifMatch, true, CurrentActor.id()));
    }

    private static ResponseEntity<Vendor> ok(Vendor vendor) {
        return ResponseEntity.ok().eTag(EntityTags.of(vendor.version())).body(vendor);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}

package com.saravanan.erp.masterdata.organisation.taxregistration;

import static com.saravanan.erp.masterdata.organisation.OrganisationPermissions.MANAGE_TAX_REGISTRATION;

import com.saravanan.erp.masterdata.organisation.taxregistration.TaxRegistrationDtos.CreateTaxRegistrationRequest;
import com.saravanan.erp.masterdata.organisation.taxregistration.TaxRegistrationDtos.TaxRegistrationResponse;
import com.saravanan.erp.masterdata.organisation.taxregistration.TaxRegistrationDtos.UpdateTaxRegistrationRequest;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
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
@RequestMapping("/api/master-data/v1/tax-registrations")
public class TaxRegistrationController {

    private final TaxRegistrationService service;

    public TaxRegistrationController(TaxRegistrationService service) {
        this.service = service;
    }

    @GetMapping
    public List<TaxRegistrationResponse> list(@RequestParam(required = false) UUID legalEntityId) {
        return service.list(legalEntityId).stream().map(TaxRegistrationResponse::of).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TaxRegistrationResponse> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MANAGE_TAX_REGISTRATION + "')")
    public ResponseEntity<TaxRegistrationResponse> create(@Valid @RequestBody CreateTaxRegistrationRequest request) {
        TaxRegistration registration = service.create(request.legalEntityId(), request.gstin(), request.stateCode(),
                request.registrationType(), request.effectiveFrom(), request.effectiveTo(), CurrentActor.id());
        return ResponseEntity.created(URI.create("/api/master-data/v1/tax-registrations/" + registration.getId()))
                .eTag(EntityTags.of(registration.getVersion()))
                .body(TaxRegistrationResponse.of(registration));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_TAX_REGISTRATION + "')")
    public ResponseEntity<TaxRegistrationResponse> update(@PathVariable UUID id,
                                                          @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                          @Valid @RequestBody UpdateTaxRegistrationRequest request) {
        return ok(service.update(id, ifMatch, request.registrationType(), request.effectiveTo(), CurrentActor.id()));
    }

    private static ResponseEntity<TaxRegistrationResponse> ok(TaxRegistration registration) {
        return ResponseEntity.ok().eTag(EntityTags.of(registration.getVersion())).body(TaxRegistrationResponse.of(registration));
    }
}

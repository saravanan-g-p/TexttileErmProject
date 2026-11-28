package com.saravanan.erp.masterdata.organisation.legalentity;

import static com.saravanan.erp.masterdata.organisation.OrganisationPermissions.MANAGE_LEGAL_ENTITY;

import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntityDtos.CreateLegalEntityRequest;
import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntityDtos.LegalEntityResponse;
import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntityDtos.UpdateLegalEntityRequest;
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
@RequestMapping("/api/master-data/v1/legal-entities")
public class LegalEntityController {

    private final LegalEntityService service;

    public LegalEntityController(LegalEntityService service) {
        this.service = service;
    }

    @GetMapping
    public List<LegalEntityResponse> list(@RequestParam(required = false) Boolean active) {
        return service.list(active).stream().map(LegalEntityResponse::of).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<LegalEntityResponse> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MANAGE_LEGAL_ENTITY + "')")
    public ResponseEntity<LegalEntityResponse> create(@Valid @RequestBody CreateLegalEntityRequest request) {
        LegalEntity entity = service.create(request.code(), request.legalName(), request.pan(), request.fyStartMonth(), CurrentActor.id());
        return ResponseEntity.created(URI.create("/api/master-data/v1/legal-entities/" + entity.getId()))
                .eTag(EntityTags.of(entity.getVersion()))
                .body(LegalEntityResponse.of(entity));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_LEGAL_ENTITY + "')")
    public ResponseEntity<LegalEntityResponse> update(@PathVariable UUID id,
                                                      @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                      @Valid @RequestBody UpdateLegalEntityRequest request) {
        return ok(service.rename(id, ifMatch, request.legalName(), CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_LEGAL_ENTITY + "')")
    public ResponseEntity<LegalEntityResponse> deactivate(@PathVariable UUID id,
                                                          @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.deactivate(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_LEGAL_ENTITY + "')")
    public ResponseEntity<LegalEntityResponse> activate(@PathVariable UUID id,
                                                        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.activate(id, ifMatch, CurrentActor.id()));
    }

    private static ResponseEntity<LegalEntityResponse> ok(LegalEntity entity) {
        return ResponseEntity.ok().eTag(EntityTags.of(entity.getVersion())).body(LegalEntityResponse.of(entity));
    }
}

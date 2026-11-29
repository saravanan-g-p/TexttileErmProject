package com.saravanan.erp.masterdata.access;

import static com.saravanan.erp.platform.security.PermissionCatalog.ACCESS_ROLE_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.ACCESS_USER_MANAGE;

import com.saravanan.erp.masterdata.access.AccessDtos.CreateUserRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.ResetPasswordRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.RoleRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.RoleResponse;
import com.saravanan.erp.masterdata.access.AccessDtos.UpdateRoleRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.UpdateUserRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.UserPage;
import com.saravanan.erp.masterdata.access.AccessDtos.UserResponse;
import com.saravanan.erp.masterdata.access.UserService.UserDetails;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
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
@RequestMapping("/api/master-data/v1")
public class AccessController {

    private static final String BASE = "/api/master-data/v1";

    private final UserService users;
    private final RoleService roles;

    public AccessController(UserService users, RoleService roles) {
        this.users = users;
        this.roles = roles;
    }

    // ------------------------------------------------------------------ users

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public UserPage searchUsers(@RequestParam(required = false) @Size(max = 40) String q,
                                @RequestParam(required = false) Boolean active,
                                @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return users.search(q, active, page, size);
    }

    @GetMapping("/users/{id}")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> getUser(@PathVariable UUID id) {
        return ok(users.get(id));
    }

    @PostMapping("/users")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> createUser(@Valid @RequestBody CreateUserRequest request) {
        UserResponse created = users.create(request.username(), request.password(), new UserDetails(request.displayName(),
                request.roleIds(), request.allLocations(), request.locationIds(), request.defaultLocationId()), CurrentActor.id());
        return ResponseEntity.created(URI.create(BASE + "/users/" + created.id())).eTag(EntityTags.of(created.version())).body(created);
    }

    @PutMapping("/users/{id}")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> updateUser(@PathVariable UUID id,
                                                   @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                   @Valid @RequestBody UpdateUserRequest request) {
        return ok(users.update(id, ifMatch, new UserDetails(request.displayName(), request.roleIds(), request.allLocations(),
                request.locationIds(), request.defaultLocationId()), CurrentActor.id()));
    }

    @PostMapping("/users/{id}:reset-password")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> resetPassword(@PathVariable UUID id, @Valid @RequestBody ResetPasswordRequest request) {
        return ok(users.resetPassword(id, request.newPassword(), CurrentActor.id()));
    }

    @PostMapping("/users/{id}:unlock")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> unlock(@PathVariable UUID id) {
        return ok(users.unlock(id, CurrentActor.id()));
    }

    @PostMapping("/users/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> deactivateUser(@PathVariable UUID id,
                                                       @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(users.setActive(id, ifMatch, false, CurrentActor.id()));
    }

    @PostMapping("/users/{id}:activate")
    @PreAuthorize("hasAuthority('" + ACCESS_USER_MANAGE + "')")
    public ResponseEntity<UserResponse> activateUser(@PathVariable UUID id,
                                                     @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(users.setActive(id, ifMatch, true, CurrentActor.id()));
    }

    // ------------------------------------------------------------------ roles

    @GetMapping("/roles")
    public List<RoleResponse> listRoles() {
        return roles.list();
    }

    @GetMapping("/roles/{id}")
    public ResponseEntity<RoleResponse> getRole(@PathVariable UUID id) {
        RoleResponse role = roles.get(id);
        return ResponseEntity.ok().eTag(EntityTags.of(role.version())).body(role);
    }

    @PostMapping("/roles")
    @PreAuthorize("hasAuthority('" + ACCESS_ROLE_MANAGE + "')")
    public ResponseEntity<RoleResponse> createRole(@Valid @RequestBody RoleRequest request) {
        RoleResponse role = roles.create(request.code(), request.name(), request.description(), request.permissions(), CurrentActor.id());
        return ResponseEntity.created(URI.create(BASE + "/roles/" + role.id())).eTag(EntityTags.of(role.version())).body(role);
    }

    @PutMapping("/roles/{id}")
    @PreAuthorize("hasAuthority('" + ACCESS_ROLE_MANAGE + "')")
    public ResponseEntity<RoleResponse> updateRole(@PathVariable UUID id,
                                                   @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                   @Valid @RequestBody UpdateRoleRequest request) {
        RoleResponse role = roles.update(id, ifMatch, request.name(), request.description(), request.permissions(), CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(role.version())).body(role);
    }

    @PostMapping("/roles/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + ACCESS_ROLE_MANAGE + "')")
    public ResponseEntity<RoleResponse> deactivateRole(@PathVariable UUID id,
                                                       @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        RoleResponse role = roles.setActive(id, ifMatch, false, CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(role.version())).body(role);
    }

    @PostMapping("/roles/{id}:activate")
    @PreAuthorize("hasAuthority('" + ACCESS_ROLE_MANAGE + "')")
    public ResponseEntity<RoleResponse> activateRole(@PathVariable UUID id,
                                                     @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        RoleResponse role = roles.setActive(id, ifMatch, true, CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(role.version())).body(role);
    }

    private static ResponseEntity<UserResponse> ok(UserResponse user) {
        return ResponseEntity.ok().eTag(EntityTags.of(user.version())).body(user);
    }
}

package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.masterdata.access.AccessDtos.ChangePasswordRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.LoginRequest;
import com.saravanan.erp.masterdata.access.AccessDtos.LoginResponse;
import com.saravanan.erp.masterdata.access.AccessDtos.PermissionGroup;
import com.saravanan.erp.masterdata.access.AccessDtos.SessionUser;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.security.PermissionCatalog;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/master-data/v1")
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    /** Public: listed in {@code erp.security.oidc.public-paths}. */
    @PostMapping("/auth/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(auth.login(request.username(), request.password()));
    }

    @GetMapping("/auth/me")
    public SessionUser me() {
        return auth.me(CurrentActor.id());
    }

    @PostMapping("/auth/change-password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        auth.changePassword(CurrentActor.id(), request.currentPassword(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/permissions")
    public List<PermissionGroup> permissions() {
        return AccessDtos.groups(PermissionCatalog.GROUPS);
    }
}

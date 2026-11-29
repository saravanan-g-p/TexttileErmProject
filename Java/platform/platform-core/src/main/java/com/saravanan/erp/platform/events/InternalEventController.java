package com.saravanan.erp.platform.events;

import com.saravanan.erp.platform.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives events delivered by another service's {@link HttpEventTransport}. Not reachable through the
 * browser proxy or gateway (they route {@code /api/**} only), and it requires the shared event token, which
 * is compared in constant time. 204 means applied or already applied; any error makes the sender retry.
 */
@RestController
public class InternalEventController {

    public static final String UNAUTHORISED = "EVENT_TOKEN_INVALID";

    private final EventDispatcher dispatcher;
    private final byte[] expected;

    public InternalEventController(EventDispatcher dispatcher, EventsProperties properties) {
        this.dispatcher = dispatcher;
        this.expected = properties.tokenConfigured() ? properties.token().getBytes(StandardCharsets.UTF_8) : null;
    }

    @PostMapping(path = HttpEventTransport.PATH, consumes = "application/json")
    public ResponseEntity<Void> receive(@RequestHeader(name = HttpEventTransport.TOKEN_HEADER, required = false) String token,
                                        @RequestBody String payload) {
        if (expected == null || token == null
                || !MessageDigest.isEqual(expected, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, UNAUTHORISED, "Missing or wrong event token");
        }
        dispatcher.dispatch(payload);
        return ResponseEntity.noContent().build();
    }
}

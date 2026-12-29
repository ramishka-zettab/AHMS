package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PublicEndpoint;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Offline upload API. Not marked with one permission key on purpose: what a user may upload depends on the kind of
 * change, so {@link SyncUploadService} checks the owning module's permission for every change. The security chain
 * still refuses anonymous callers ({@link PublicEndpoint} only tells the architecture test this is deliberate).
 */
@RestController
@RequestMapping("/api/v1/sync")
@PublicEndpoint
public class SyncUploadController {

    /** The secret a computer got when it was registered; a header so it is never part of a stored body. */
    static final String DEVICE_CREDENTIAL_HEADER = "X-Device-Credential";

    private final SyncUploadService service;

    SyncUploadController(SyncUploadService service) {
        this.service = service;
    }

    @PostMapping("/upload")
    public SyncUpload.Response upload(@AuthenticationPrincipal AhmsPrincipal principal,
            @RequestHeader(name = DEVICE_CREDENTIAL_HEADER, required = false) String credential,
            @RequestBody SyncUpload.Request request, HttpServletRequest http) {
        return service.upload(principal, http.getRemoteAddr(), credential, request);
    }
}

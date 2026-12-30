package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PublicEndpoint;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Offline pull API. Like the upload API it has no single permission key: each {@link SyncRecordFeed} says who may
 * hold its records. The security chain still refuses anonymous callers.
 */
@RestController
@RequestMapping("/api/v1/sync")
@PublicEndpoint
public class SyncPullController {

    private final SyncPullService service;

    SyncPullController(SyncPullService service) {
        this.service = service;
    }

    @GetMapping("/changes")
    public SyncPull.Response changes(@AuthenticationPrincipal AhmsPrincipal principal, @RequestParam String deviceId,
            @RequestParam(required = false) String since,
            @RequestHeader(name = SyncUploadController.DEVICE_CREDENTIAL_HEADER, required = false) String credential,
            HttpServletRequest http) {
        return service.pull(principal, http.getRemoteAddr(), deviceId, credential, since);
    }
}

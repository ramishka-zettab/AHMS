package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin API for the device registry: register, list and revoke computers.
 *
 * <p>Every endpoint needs {@code settings.edit} (AHMS-126). The controller exists only when
 * {@code ahms.sync.device.api.enabled=true} (local and test profiles). Turning it on in staging or production is a
 * separate decision.
 */
@RestController
@RequestMapping("/api/v1/devices")
@ConditionalOnProperty(name = "ahms.sync.device.api.enabled", havingValue = "true")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class DeviceController {

    /** The body of a registration. */
    public record RegisterRequest(String shortName, String department, boolean wardMain) {
    }

    private final DeviceService devices;

    DeviceController(DeviceService devices) {
        this.devices = devices;
    }

    /** The response carries the credential: this is the only time it can be read. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RegisteredDevice register(@RequestBody RegisterRequest request, @AuthenticationPrincipal AhmsPrincipal actor) {
        return devices.register(request.shortName(), request.department(), request.wardMain(), actor.userId());
    }

    @GetMapping
    public List<DeviceView> list() {
        return devices.list();
    }

    @PostMapping("/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal actor) {
        devices.revoke(id, actor.userId());
    }
}

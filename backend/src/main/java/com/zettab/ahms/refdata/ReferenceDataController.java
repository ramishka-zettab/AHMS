package com.zettab.ahms.refdata;

import com.zettab.ahms.security.PublicEndpoint;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Dropdown lists for forms. Open to every signed-in user (the security chain already refuses anonymous callers):
 * every screen needs its lists and they hold no personal data. Only active items are returned. The whole-set
 * response carries an ETag so the offline pull and browsers can skip an unchanged download.
 */
@RestController
@RequestMapping("/api/v1/reference-data")
@PublicEndpoint
public class ReferenceDataController {

    private final ReferenceDataService service;

    ReferenceDataController(ReferenceDataService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<RefSnapshot> all(@RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        RefSnapshot snapshot = service.activeSnapshot();
        String etag = "\"" + snapshot.version() + "\"";
        boolean unchanged = matches(ifNoneMatch, etag);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(unchanged ? HttpStatus.NOT_MODIFIED : HttpStatus.OK)
            .eTag(etag).cacheControl(CacheControl.noCache().cachePrivate());
        return unchanged ? response.build() : response.body(snapshot);
    }

    /** True when the If-None-Match header lists the current ETag (weak form W/"x", several values and * included). */
    static boolean matches(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String value = candidate.strip();
            if (value.equals("*") || (value.startsWith("W/") ? value.substring(2) : value).equals(etag)) {
                return true;
            }
        }
        return false;
    }

    @GetMapping("/{key}")
    public RefList one(@PathVariable String key) {
        return service.find(key).map(RefList::activeOnly)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}

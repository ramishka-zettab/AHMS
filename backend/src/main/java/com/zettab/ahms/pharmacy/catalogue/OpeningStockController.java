package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.StoreAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Opening stock of the pharmacy counter (AHMS-265): it receives stock, so it needs that key and store. */
@RestController
@RequestMapping("/api/v1/pharmacy/opening-stock")
@PreAuthorize("hasPermission(null, 'inventory.receive')")
public class OpeningStockController {

    private final OpeningStockService service;

    OpeningStockController(OpeningStockService service) {
        this.service = service;
    }

    @PostMapping(path = "/check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport check(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal) throws IOException {
        requireCounter(principal);
        return service.check(file.getBytes());
    }

    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport importFile(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        requireCounter(principal);
        return service.importFile(file.getBytes(), principal.userId(), request.getRemoteAddr());
    }

    private static void requireCounter(AhmsPrincipal principal) {
        DataScope.of(principal).requireStore(OpeningStockService.LOCATION, StoreAccess.WRITE, "inventory.receive");
    }
}

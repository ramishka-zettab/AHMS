package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

/**
 * Opening stock of the pharmacy counter (AHMS-265). The counter has no store-scope level: acting for it means holding
 * {@code inventory.receive} (docs/modules/M05-stock.md). A limited grant is not defined for this, so it is refused.
 */
@RestController
@RequestMapping("/api/v1/pharmacy/opening-stock")
@PreAuthorize("hasPermission(null, 'inventory.receive')")
public class OpeningStockController {

    private final OpeningStockService service;
    private final long maxFileBytes;

    OpeningStockController(OpeningStockService service, @Value("${ahms.catalogue.import.max-file-size}") DataSize maxFileSize) {
        this.service = service;
        this.maxFileBytes = maxFileSize.toBytes();
    }

    @PostMapping(path = "/check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport check(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal) throws IOException {
        requireCounter(principal);
        return service.check(bytes(file));
    }

    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport importFile(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        requireCounter(principal);
        return service.importFile(bytes(file), principal.userId(), request.getRemoteAddr());
    }

    /** This import's own limit; the server-wide one is higher, for patient documents. */
    private byte[] bytes(MultipartFile file) throws IOException {
        if (file.getSize() > maxFileBytes) {
            throw new MaxUploadSizeExceededException(maxFileBytes);
        }
        return file.getBytes();
    }

    private static void requireCounter(AhmsPrincipal principal) {
        if (principal.isLimited("inventory.receive")) {
            throw new ScopeViolationException("opening stock needs a full inventory.receive grant");
        }
    }
}

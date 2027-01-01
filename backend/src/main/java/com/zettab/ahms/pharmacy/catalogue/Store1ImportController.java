package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.StoreAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

/** Import of the Head Office store's item list (AHMS-142). Needs full access to Store 1. */
@RestController
@RequestMapping("/api/v1/stores/store1/items/import")
@PreAuthorize("hasPermission(null, 'store1.receive')")
public class Store1ImportController {

    private final Store1ImportService service;
    private final long maxFileBytes;

    Store1ImportController(Store1ImportService service,
            @Value("${ahms.catalogue.import.max-file-size}") DataSize maxFileSize) {
        this.service = service;
        this.maxFileBytes = maxFileSize.toBytes();
    }

    @PostMapping(path = "/check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport check(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal) throws IOException {
        requireStore(principal);
        return service.check(bytes(file));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport importFile(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        requireStore(principal);
        return service.importFile(bytes(file), principal.userId(), request.getRemoteAddr());
    }

    private byte[] bytes(MultipartFile file) throws IOException {
        if (file.getSize() > maxFileBytes) {
            throw new MaxUploadSizeExceededException(maxFileBytes);
        }
        return file.getBytes();
    }

    private static void requireStore(AhmsPrincipal principal) {
        DataScope.of(principal).requireStore("S1", StoreAccess.WRITE, "store1.receive");
    }
}

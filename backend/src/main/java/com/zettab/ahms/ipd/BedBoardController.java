package com.zettab.ahms.ipd;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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

/** The bed board (AHMS-79); {@link BedBoardService} narrows it to what the user may see. */
@RestController
@RequestMapping("/api/v1/ipd/bed-board")
@PreAuthorize("hasPermission(null, 'bed.allocate')")
public class BedBoardController {

    private final BedBoardService service;

    BedBoardController(BedBoardService service) {
        this.service = service;
    }

    @GetMapping
    public BedBoard board(@AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest http) {
        return service.board(principal, http.getRemoteAddr());
    }

    @PostMapping("/beds/{id}/state")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(@PathVariable long id, @Valid @RequestBody BedStateRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest http) {
        service.change(id, body, principal, http.getRemoteAddr());
    }
}

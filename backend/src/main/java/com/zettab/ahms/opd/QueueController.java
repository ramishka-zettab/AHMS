package com.zettab.ahms.opd;

import com.zettab.ahms.security.AhmsPrincipal;
import java.util.List;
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

/** Today's OPD queues. The waiting-room screen is a signed-in page too: there is no public queue data. */
@RestController
@RequestMapping("/api/v1/opd/queue")
@PreAuthorize("hasPermission(null, 'appointment.manage')")
public class QueueController {

    private final QueueService queue;

    QueueController(QueueService queue) {
        this.queue = queue;
    }

    @GetMapping
    public QueueBoard board() {
        return queue.board();
    }

    @GetMapping("/display")
    public List<DisplayRoom> display() {
        return queue.display();
    }

    @GetMapping("/tokens/{tokenId}")
    public QueueTicket ticket(@PathVariable long tokenId) {
        return queue.ticket(tokenId);
    }

    @PostMapping("/doctors/{doctorId}/call-next")
    public QueueRoom callNext(@PathVariable long doctorId, @RequestBody CallNextRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return queue.callNext(doctorId, body.currentTokenId(), principal.userId());
    }

    @PostMapping("/appointments/{appointmentId}/check-in")
    @ResponseStatus(HttpStatus.CREATED)
    public QueueTicket checkIn(@PathVariable long appointmentId,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return queue.checkIn(appointmentId, principal.userId());
    }
}

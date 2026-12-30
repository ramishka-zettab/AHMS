package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * An administrator's review of the held changes (AHMS-273). Only a full {@code conflict.resolve} grant gets anywhere,
 * and nobody opens or decides an entry they sent or are named as the author of. It may show patient details that the
 * reviewer could not otherwise see (the project owner's decision), so every opening is audited.
 */
@Service
public class HeldReviewService {

    static final String VIEWED_AUDIT = "SYNC_HELD_VIEWED";
    private final HeldChanges heldChanges;
    private final SyncUploadService uploads;
    private final UserNameService userNames;
    private final AuditService audit;

    HeldReviewService(HeldChanges heldChanges, SyncUploadService uploads, UserNameService userNames,
            AuditService audit) {
        this.heldChanges = heldChanges;
        this.uploads = uploads;
        this.userNames = userNames;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResult<HeldView> list(PageQuery page, AhmsPrincipal principal) {
        requireFullGrant(principal);
        List<HeldChanges.Row> rows = heldChanges.openRows(page.size(), (long) page.page() * page.size());
        Map<Long, String> names = names(rows);
        return PageResult.of(rows.stream().map(row -> view(row, names, principal)).toList(), page,
            heldChanges.openCount());
    }

    @Transactional
    public HeldDetailView get(long id, AhmsPrincipal principal, String ip) {
        HeldChanges.Row row = find(id, principal);
        if (!HeldChanges.OPEN.equals(row.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        HeldCopy entry = heldChanges.open(row.sealed(), row.binding()).orElse(null);
        audit.record(new AuditEvent(principal.userId(), null, ip, VIEWED_AUDIT, SyncUploadService.HELD_ENTITY,
            String.valueOf(id), null, null, SyncUploadService.heldDetails(row)));
        return new HeldDetailView(view(row, names(List.of(row)), principal), entry == null ? null : entry.payload(),
            entry == null);
    }

    /** Not transactional: the apply step runs its own transaction, so that a module's refusal rolls back alone. */
    public HeldDecision approve(long id, AhmsPrincipal principal, String ip) {
        return uploads.approve(find(id, principal), principal.userId(), ip);
    }

    public HeldDecision refuse(long id, AhmsPrincipal principal, String ip) {
        return uploads.refuse(find(id, principal), principal.userId(), ip);
    }

    private HeldChanges.Row find(long id, AhmsPrincipal principal) {
        requireFullGrant(principal);
        HeldChanges.Row row = heldChanges.byId(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (isInvolved(row, principal)) {
            throw new AccessDeniedException("the sender and the author may not review an entry");
        }
        return row;
    }

    private static void requireFullGrant(AhmsPrincipal principal) {
        if (principal.isLimited(ConflictService.PERMISSION)) {
            throw new AccessDeniedException("held entries need a full grant");
        }
    }

    private static boolean isInvolved(HeldChanges.Row row, AhmsPrincipal principal) {
        return principal.userId().equals(row.senderId()) || principal.userId().equals(row.authorId());
    }

    private Map<Long, String> names(List<HeldChanges.Row> rows) {
        return userNames.names(rows.stream().flatMap(r -> Stream.of(r.authorId(), r.senderId()))
            .map(UserIds::accountNumber).filter(Objects::nonNull).distinct().toList());
    }

    private static HeldView view(HeldChanges.Row row, Map<Long, String> names, AhmsPrincipal principal) {
        Long author = UserIds.accountNumber(row.authorId());
        Long sender = UserIds.accountNumber(row.senderId());
        return new HeldView(row.id(), row.deviceId(), row.seq(), row.changeType(), row.authorId(),
            author == null ? null : names.get(author), row.senderId(), sender == null ? null : names.get(sender),
            row.eventAt(), row.enteredAt(), row.receivedAt(), row.related(), row.alreadySettled(),
            !isInvolved(row, principal));
    }
}

package com.nextbank.transfer.application;

import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.application.security.Audit;
import com.nextbank.transfer.application.security.Caller;
import com.nextbank.transfer.application.security.ForbiddenException;
import com.nextbank.transfer.application.security.Role;
import com.nextbank.transfer.domain.Transfer;
import java.util.List;
import java.util.UUID;

public class TransferQueryService {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    private final TransferRepository transfers;

    public TransferQueryService(TransferRepository transfers) {
        this.transfers = transfers;
    }

    /**
     * Newest first. A customer lists THEIR OWN transfers (a different {@code initiatedBy} is refused, not answered
     * with an empty list); an operator lists everyone's, optionally for one user.
     */
    public TransferPage list(Caller caller, UUID initiatedBy, TransferCursor after, Integer limit) {
        int effective = limit == null ? DEFAULT_LIMIT : limit;
        if (effective < 1 || effective > MAX_LIMIT) {
            throw new InvalidPageRequestException("limit must be between 1 and " + MAX_LIMIT);
        }
        UUID scope;
        if (caller.has(Role.ADMIN)) {
            scope = initiatedBy;
        } else if (caller.has(Role.CUSTOMER)) {
            if (initiatedBy != null && !initiatedBy.equals(caller.subject())) {
                Audit.denied(caller, "transfer.list", "initiatedBy=" + initiatedBy);
                throw new ForbiddenException("Customers can only list their own transfers");
            }
            scope = caller.subject();
        } else {
            Audit.denied(caller, "transfer.list", "initiatedBy=" + initiatedBy);
            throw new ForbiddenException("This operation requires the CUSTOMER or ADMIN role");
        }
        List<Transfer> rows = transfers.findPage(scope, after, effective + 1);
        boolean more = rows.size() > effective;
        List<Transfer> items = rows.stream().limit(effective).toList();
        Transfer last = items.isEmpty() ? null : items.get(items.size() - 1);
        return new TransferPage(items, more ? new TransferCursor(last.createdAt(), last.id()) : null);
    }

    /** The initiator or an admin. For anyone else the transfer behaves exactly as if it did not exist (404, not 403). */
    public Transfer get(Caller caller, UUID id) {
        Transfer transfer = transfers.findById(id).orElseThrow(() -> new TransferNotFoundException(id));
        boolean visible = caller.has(Role.ADMIN)
                || (caller.has(Role.CUSTOMER) && transfer.initiatedBy().equals(caller.subject()));
        if (!visible) {
            Audit.denied(caller, "transfer.read", id.toString());
            throw new TransferNotFoundException(id);
        }
        return transfer;
    }
}

package com.nextbank.transfer.application;

import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.application.security.Audit;
import com.nextbank.transfer.application.security.Caller;
import com.nextbank.transfer.application.security.Role;
import com.nextbank.transfer.domain.Transfer;
import java.util.UUID;

public class TransferQueryService {

    private final TransferRepository transfers;

    public TransferQueryService(TransferRepository transfers) {
        this.transfers = transfers;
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

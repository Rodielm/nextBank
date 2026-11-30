package com.nextbank.transfer.application;

import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.Transfer;
import java.util.UUID;

public class TransferQueryService {

    private final TransferRepository transfers;

    public TransferQueryService(TransferRepository transfers) {
        this.transfers = transfers;
    }

    public Transfer get(UUID id) {
        return transfers.findById(id).orElseThrow(() -> new TransferNotFoundException(id));
    }
}

package com.nextbank.transfer.application;

import com.nextbank.transfer.domain.Transfer;
import java.util.List;

public record TransferPage(List<Transfer> items, TransferCursor next) {}

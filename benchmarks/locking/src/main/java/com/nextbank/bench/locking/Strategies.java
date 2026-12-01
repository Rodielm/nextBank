package com.nextbank.bench.locking;

import java.util.List;

final class Strategies {

    static final List<Strategy> ALL = List.of(new PessimisticOrdered(), new Optimistic(), new AtomicUpdate(true), new AtomicUpdate(false));

    private Strategies() {}

    static Strategy byName(String name) {
        return ALL.stream().filter(s -> s.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown strategy " + name));
    }
}

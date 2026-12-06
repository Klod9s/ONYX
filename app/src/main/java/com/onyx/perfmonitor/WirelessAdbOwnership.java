package com.onyx.perfmonitor;

import java.util.function.IntPredicate;

/** Sampling authorization, not physical transport lifetime. Access under the transport lock. */
final class WirelessAdbOwnership {
    static final class Ticket {
        final Object client, transport;
        final int generation;
        Ticket(Object client, int generation, Object transport) {
            this.client = client;
            this.generation = generation;
            this.transport = transport;
        }
    }

    private Ticket current;

    Ticket claim(Object client, int generation, Object transport) {
        if (current == null || current.client != client || current.generation != generation
                || current.transport != transport)
            current = new Ticket(client, generation, transport);
        return current;
    }

    boolean accepts(Ticket ticket, IntPredicate generationCurrent) {
        return ticket != null && ticket == current
                && (ticket.generation == 0 || generationCurrent.test(ticket.generation));
    }

    Ticket current() { return current; }

    boolean release(Object client) {
        if (current == null || current.client != client) return false;
        current = null;
        return true;
    }

    void clear() { current = null; }
}

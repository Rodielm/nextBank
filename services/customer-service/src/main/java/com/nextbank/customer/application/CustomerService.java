package com.nextbank.customer.application;

import com.nextbank.customer.application.event.CustomerBlocked;
import com.nextbank.customer.application.event.CustomerEmailChanged;
import com.nextbank.customer.application.event.CustomerRegistered;
import com.nextbank.customer.application.event.CustomerUnblocked;
import com.nextbank.customer.application.port.CustomerRepository;
import com.nextbank.customer.application.port.EventPublisher;
import com.nextbank.customer.application.security.Audit;
import com.nextbank.customer.application.security.Caller;
import com.nextbank.customer.application.security.Role;
import com.nextbank.customer.domain.Customer;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the customer context. A customer only ever acts on THEIR OWN profile (the id is the caller's
 * token subject, never a request parameter), so there is no object id to tamper with. Operators read any profile
 * and may block or unblock it.
 */
@Service
public class CustomerService {

    static final int MAX_PAGE = 100;

    private final CustomerRepository customers;
    private final EventPublisher events;
    private final Clock clock;

    CustomerService(CustomerRepository customers, EventPublisher events, Clock clock) {
        this.customers = customers;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Creates the caller's profile or updates it (PUT semantics: repeating the same request changes nothing and
     * emits nothing). An event is written in the same transaction when the profile is new or its address changed.
     */
    @Transactional
    public CustomerView registerOrUpdateMe(Caller caller, String fullName, String email) {
        caller.require(Role.CUSTOMER);
        Instant now = clock.instant();
        Customer fresh = Customer.register(caller.subject(), fullName, email, now);
        if (customers.insertIfAbsent(fresh)) {
            events.publish(new CustomerRegistered(UUID.randomUUID(), now, MDC.get("correlationId"), fresh.id(),
                    fresh.fullName(), fresh.email()));
            Audit.allowed(caller, "customer.register", fresh.id().toString());
            return CustomerView.of(fresh);
        }
        // Not inserted: either this user already has a profile, or the address belongs to someone else.
        Customer existing = customers.findByIdForUpdate(caller.subject()).orElseThrow(EmailAlreadyUsedException::new);
        Customer.Change change = existing.updateProfile(fullName, email, now);
        if (change != Customer.Change.NONE) {
            customers.update(existing);
        }
        if (change == Customer.Change.EMAIL_CHANGED) {
            events.publish(new CustomerEmailChanged(UUID.randomUUID(), now, MDC.get("correlationId"), existing.id(),
                    existing.fullName(), existing.email()));
        }
        Audit.allowed(caller, "customer.update", existing.id().toString());
        return CustomerView.of(existing);
    }

    @Transactional(readOnly = true)
    public CustomerView me(Caller caller) {
        caller.require(Role.CUSTOMER);
        return customers.findById(caller.subject()).map(CustomerView::of).orElseThrow(CustomerNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public CustomerView get(Caller caller, UUID id) {
        caller.require(Role.ADMIN);
        Audit.allowed(caller, "customer.read", id.toString());
        return customers.findById(id).map(CustomerView::of).orElseThrow(CustomerNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public CustomerPage list(Caller caller, UUID after, int limit) {
        caller.require(Role.ADMIN);
        if (limit < 1 || limit > MAX_PAGE) {
            throw new InvalidPageRequestException("limit must be between 1 and " + MAX_PAGE);
        }
        List<Customer> rows = customers.page(after, limit + 1);
        boolean more = rows.size() > limit;
        List<CustomerView> items = rows.stream().limit(limit).map(CustomerView::of).toList();
        return new CustomerPage(items, more ? items.get(items.size() - 1).id() : null);
    }

    @Transactional
    public CustomerView block(Caller caller, UUID id) {
        return setBlocked(caller, id, true);
    }

    @Transactional
    public CustomerView unblock(Caller caller, UUID id) {
        return setBlocked(caller, id, false);
    }

    private CustomerView setBlocked(Caller caller, UUID id, boolean blocked) {
        caller.require(Role.ADMIN);
        Customer c = customers.findByIdForUpdate(id).orElseThrow(CustomerNotFoundException::new);
        Instant now = clock.instant();
        boolean changed = blocked ? c.block(now) : c.unblock(now);
        if (changed) {
            customers.update(c);
            // same transaction as the status change: the event exists if and only if the change committed
            events.publish(blocked
                    ? new CustomerBlocked(UUID.randomUUID(), now, MDC.get("correlationId"), c.id())
                    : new CustomerUnblocked(UUID.randomUUID(), now, MDC.get("correlationId"), c.id()));
        }
        Audit.allowed(caller, blocked ? "customer.block" : "customer.unblock", id.toString());
        return CustomerView.of(c);
    }
}

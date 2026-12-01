package com.nextbank.customer.application.port;

import com.nextbank.customer.domain.Customer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CustomerRepository {

    /**
     * Inserts the customer unless a row would violate a unique constraint (atomic, so two concurrent first
     * requests of the same user cannot both create it).
     *
     * @return true if inserted; false if the id already exists OR the address belongs to another customer (the
     *         caller tells them apart by loading its own row)
     */
    boolean insertIfAbsent(Customer customer);

    /** Loads with a row lock, so concurrent updates of one profile are serialised. */
    Optional<Customer> findByIdForUpdate(UUID id);

    Optional<Customer> findById(UUID id);

    /** @throws com.nextbank.customer.application.EmailAlreadyUsedException if another customer has the address */
    void update(Customer customer);

    /** Customers ordered by id, strictly after {@code after} (null = from the start). */
    List<Customer> page(UUID after, int limit);
}

package com.nextbank.customer.adapter.out.persistence;

import com.nextbank.customer.application.EmailAlreadyUsedException;
import com.nextbank.customer.application.port.CustomerRepository;
import com.nextbank.customer.domain.Customer;
import com.nextbank.customer.domain.CustomerStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL with bound parameters only. The unique index, not the application, decides who owns an address. */
@Repository
class CustomerPersistenceAdapter implements CustomerRepository {

    private static final String COLUMNS = "id, full_name, email, status, created_at, updated_at";

    private final JdbcClient jdbc;

    CustomerPersistenceAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(Customer c) {
        // No conflict target on purpose: DO NOTHING then covers EVERY unique index (id and email) and waits for a
        // concurrent uncommitted insert to resolve. With "on conflict (id)" a racing request of the same user
        // would instead fail on the email index and be wrongly reported as a taken address.
        return jdbc.sql("""
                insert into customer (id, full_name, email, status, created_at, updated_at)
                values (:id, :name, :email, :status, :created, :updated)
                on conflict do nothing""")
                .param("id", c.id()).param("name", c.fullName()).param("email", c.email())
                .param("status", c.status().name()).param("created", utc(c.createdAt()))
                .param("updated", utc(c.updatedAt())).update() == 1;
    }

    @Override
    public Optional<Customer> findByIdForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from customer where id = :id for update").param("id", id)
                .query(CustomerPersistenceAdapter::map).optional();
    }

    @Override
    public Optional<Customer> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from customer where id = :id").param("id", id)
                .query(CustomerPersistenceAdapter::map).optional();
    }

    @Override
    public void update(Customer c) {
        try {
            jdbc.sql("""
                    update customer set full_name = :name, email = :email, status = :status, updated_at = :updated
                    where id = :id""")
                    .param("id", c.id()).param("name", c.fullName()).param("email", c.email())
                    .param("status", c.status().name()).param("updated", utc(c.updatedAt())).update();
        } catch (DuplicateKeyException e) {
            throw new EmailAlreadyUsedException();
        }
    }

    @Override
    public List<Customer> page(UUID after, int limit) {
        if (after == null) {
            return jdbc.sql("select " + COLUMNS + " from customer order by id limit :limit").param("limit", limit)
                    .query(CustomerPersistenceAdapter::map).list();
        }
        return jdbc.sql("select " + COLUMNS + " from customer where id > :after order by id limit :limit")
                .param("after", after).param("limit", limit).query(CustomerPersistenceAdapter::map).list();
    }

    private static Customer map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return Customer.restore(rs.getObject("id", UUID.class), rs.getString("full_name"), rs.getString("email"),
                CustomerStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utc(java.time.Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}

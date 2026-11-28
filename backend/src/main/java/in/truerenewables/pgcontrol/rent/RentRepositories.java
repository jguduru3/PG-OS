package in.truerenewables.pgcontrol.rent;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Optional;

public final class RentRepositories {
    private RentRepositories() {}

    public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select i from Invoice i where i.id = :id")
        Optional<Invoice> lockById(Long id);

        Optional<Invoice> findByTenantIdAndPeriod(Long tenantId, LocalDate period);
    }

    public interface PaymentRepository extends JpaRepository<Payment, Long> {
        boolean existsByInvoiceIdAndStatus(Long invoiceId, Payment.Status status);
    }
}

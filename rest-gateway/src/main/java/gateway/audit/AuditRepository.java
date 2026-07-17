package gateway.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

// Spring Data JPA repository for the audit log; the query is derived from the
// method name (newest 50 entries first).
public interface AuditRepository extends JpaRepository<AuditEntry, Long> {

    List<AuditEntry> findTop50ByOrderByIdDesc();
}

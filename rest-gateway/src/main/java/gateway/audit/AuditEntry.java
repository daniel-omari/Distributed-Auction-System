package gateway.audit;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

// One state-changing gateway call (register / create / bid / close), stored so
// there is a queryable history of what went through the API and when.
@Entity
@Table(name = "audit_entries")
public class AuditEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Instant timestamp;
    private String action;
    private Integer userId;
    private Integer itemId;
    private String detail;

    protected AuditEntry() {
        // for JPA
    }

    private AuditEntry(String action, Integer userId, Integer itemId, String detail) {
        this.timestamp = Instant.now();
        this.action = action;
        this.userId = userId;
        this.itemId = itemId;
        this.detail = detail;
    }

    public static AuditEntry of(String action, Integer userId, Integer itemId, String detail) {
        return new AuditEntry(action, userId, itemId, detail);
    }

    public Long getId() { return id; }
    public Instant getTimestamp() { return timestamp; }
    public String getAction() { return action; }
    public Integer getUserId() { return userId; }
    public Integer getItemId() { return itemId; }
    public String getDetail() { return detail; }
}

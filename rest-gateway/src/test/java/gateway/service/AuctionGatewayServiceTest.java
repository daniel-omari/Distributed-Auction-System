package gateway.service;

import gateway.audit.AuditEntry;
import gateway.audit.AuditRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Unit tests for the gateway's service layer, with the cluster and the
// database both mocked behind their interfaces.
@ExtendWith(MockitoExtension.class)
class AuctionGatewayServiceTest {

    private static final ItemSummary CAMERA =
            new ItemSummary(3, "Camera", "DSLR", 100, 0);

    @Mock
    private AuctionBackend backend;

    @Mock
    private AuditRepository audit;

    private AuctionGatewayService service;

    @BeforeEach
    void setUp() {
        service = new AuctionGatewayService(backend, audit);
    }

    @Test
    void registerReturnsUserIdAndWritesAudit() {
        when(backend.register("a@b.com")).thenReturn(7);

        assertEquals(7, service.registerUser("a@b.com"));
        verify(audit).save(any(AuditEntry.class));
    }

    @Test
    void bidOnMissingItemIs404AndNeverReachesCluster() {
        when(backend.getItem(99)).thenReturn(Optional.empty());

        assertThrows(ItemNotFoundException.class, () -> service.placeBid(99, 1, 50));
        verify(backend, never()).placeBid(anyInt(), anyInt(), anyInt());
    }

    @Test
    void bidOutcomeIsPropagated() {
        when(backend.getItem(3)).thenReturn(Optional.of(CAMERA));
        when(backend.placeBid(1, 3, 150)).thenReturn(true);

        assertTrue(service.placeBid(3, 1, 150));
        verify(audit).save(any(AuditEntry.class));
    }

    @Test
    void rejectedBidIsStillAValidResponse() {
        when(backend.getItem(3)).thenReturn(Optional.of(CAMERA));
        when(backend.placeBid(1, 3, 5)).thenReturn(false);

        assertFalse(service.placeBid(3, 1, 5));
    }

    @Test
    void refusedCloseBecomesConflict() {
        when(backend.getItem(3)).thenReturn(Optional.of(CAMERA));
        when(backend.closeAuction(2, 3)).thenReturn(Optional.empty());

        assertThrows(CloseRefusedException.class, () -> service.closeAuction(3, 2));
    }

    @Test
    void successfulCloseReportsWinner() {
        when(backend.getItem(3)).thenReturn(Optional.of(CAMERA));
        when(backend.closeAuction(1, 3)).thenReturn(Optional.of(new SaleResult(3, 4, 150)));

        SaleResult result = service.closeAuction(3, 1);

        assertTrue(result.sold());
        assertEquals(4, result.winningUserId());
    }

    @Test
    void unknownItemLookupThrows() {
        when(backend.getItem(42)).thenReturn(Optional.empty());

        assertThrows(ItemNotFoundException.class, () -> service.getItem(42));
    }

    @Test
    void listItemsPassesThrough() {
        when(backend.listItems()).thenReturn(List.of(CAMERA));

        assertEquals(1, service.listItems().size());
        assertEquals("Camera", service.listItems().get(0).name());
    }
}

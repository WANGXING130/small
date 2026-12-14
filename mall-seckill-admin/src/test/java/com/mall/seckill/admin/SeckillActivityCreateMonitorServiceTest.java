package com.mall.seckill.admin;

import com.mall.seckill.core.entity.SeckillActivityCreation;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.trade.api.dto.SeckillStockReservation;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.port.InventoryAllocationPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillActivityCreateMonitorServiceTest {

    @Mock
    private SeckillActivityRepository activityRepository;
    @Mock
    private InventoryAllocationPort inventoryAllocationPort;

    @Test
    void shouldMarkStuckCreationsWithCutoff() {
        when(activityRepository.markStuckCreations(any(LocalDateTime.class), org.mockito.ArgumentMatchers.eq(10)))
                .thenReturn(2);
        SeckillActivityCreateMonitorService service =
                new SeckillActivityCreateMonitorService(activityRepository,
                        inventoryAllocationPort);

        assertThat(service.markStuckCreations(600, 10)).isEqualTo(2);

        verify(activityRepository).markStuckCreations(any(LocalDateTime.class),
                org.mockito.ArgumentMatchers.eq(10));
    }

    @Test
    void shouldReportActiveWithoutAllocationAndAbortedWithAllocation() {
        SeckillActivityCreateMonitorService service =
                new SeckillActivityCreateMonitorService(activityRepository,
                        inventoryAllocationPort);
        when(activityRepository.findActiveCreations(10))
                .thenReturn(List.of(creation(1L, 1, 1)));
        when(activityRepository.findCreationsByCreateStatus(3, 10))
                .thenReturn(List.of(creation(2L, 4, 3)));
        when(activityRepository.findCreationsByCreateStatus(4, 10))
                .thenReturn(List.of());
        when(inventoryAllocationPort.findSeckillReservation(1L)).thenReturn(Optional.empty());
        when(inventoryAllocationPort.findSeckillReservation(2L)).thenReturn(Optional.of(
                new SeckillStockReservation(2L,
                        List.of(new SeckillStockReserveItem(4001L, 5)))));

        SeckillActivityCreateMonitorService.ActivityCreateReconcileResult result =
                service.reconcile(10);

        assertThat(result.checked()).isEqualTo(2);
        assertThat(result.anomalies()).isEqualTo(2);
        assertThat(result.details()).containsExactly(
                "ACTIVE_WITHOUT_ALLOCATION:1",
                "ABORTED_WITH_ALLOCATION:2");
    }

    private static SeckillActivityCreation creation(long id, int status, int createStatus) {
        LocalDateTime now = LocalDateTime.now();
        return new SeckillActivityCreation(id, "test", "req-" + id, now, now.plusHours(1),
                status, 0, 900, true, 1, createStatus, null, null, null,
                null, null, null, null, now);
    }
}

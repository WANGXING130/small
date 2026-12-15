package com.mall.trade.controller;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.SeckillAllocationReleaseRequest;
import com.mall.trade.api.dto.SeckillStockReservation;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.port.InventoryAllocationPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InternalCommerceAllocationControllerTest {

    @Mock
    private InventoryAllocationPort inventoryAllocationPort;

    private InternalCommerceAllocationController controller() {
        return new InternalCommerceAllocationController(inventoryAllocationPort);
    }

    @Test
    void shouldDelegateReserveAbortReleaseAndMarkRecycled() {
        SeckillStockReserveCommand command = new SeckillStockReserveCommand(1001L,
                List.of(new SeckillStockReserveItem(2001L, 5)));

        controller().reserve(command);
        controller().abort(1001L);
        controller().release(1001L, new SeckillAllocationReleaseRequest(
                2001L, 5, "CANCEL:1001:2001", "活动取消库存释放"));
        controller().markRecycled(1001L);

        verify(inventoryAllocationPort).reserveForSeckill(command);
        verify(inventoryAllocationPort).abortSeckillReservation(1001L);
        verify(inventoryAllocationPort).releaseFromSeckill(1001L, 2001L, 5,
                "CANCEL:1001:2001", "活动取消库存释放");
        verify(inventoryAllocationPort).markAllocationRecycled(1001L);
    }

    @Test
    void shouldReturnReservationOrNotFound() {
        SeckillStockReservation reservation = new SeckillStockReservation(1001L,
                List.of(new SeckillStockReserveItem(2001L, 5)));
        when(inventoryAllocationPort.findSeckillReservation(1001L))
                .thenReturn(Optional.of(reservation));
        assertThat(controller().find(1001L).data()).isEqualTo(reservation);

        when(inventoryAllocationPort.findSeckillReservation(9999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller().find(9999L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }
}

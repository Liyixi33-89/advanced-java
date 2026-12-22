package dev.growth.trading.domain;

import dev.growth.trading.common.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrderStatusTest {
    @Test
    void createdCanTransferToPaidAndCancelled() {
        OrderStatus.CREATED.assertCanTransferTo(OrderStatus.PAID);
        OrderStatus.CREATED.assertCanTransferTo(OrderStatus.CANCELLED);
    }

    @Test
    void paidAndCancelledAreTerminal() {
        BizException paidToCancel = assertThrows(BizException.class,
                () -> OrderStatus.PAID.assertCanTransferTo(OrderStatus.CANCELLED));
        assertEquals("2002", paidToCancel.code());
        assertThrows(BizException.class, () -> OrderStatus.CANCELLED.assertCanTransferTo(OrderStatus.PAID));
        assertThrows(BizException.class, () -> OrderStatus.PAID.assertCanTransferTo(OrderStatus.PAID));
    }

    @Test
    void codeMapping() {
        assertEquals(OrderStatus.PAID, OrderStatus.fromCode(20));
        assertEquals(OrderStatus.CANCELLED, OrderStatus.fromCode(90));
        assertThrows(BizException.class, () -> OrderStatus.fromCode(999));
    }
}
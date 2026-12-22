package dev.growth.trading.domain;

import dev.growth.trading.common.BizException;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum OrderStatus {
    CREATED(10), PAID(20), CANCELLED(90);

    private final int code;
    private static final Map<OrderStatus, Set<OrderStatus>> TRANSITIONS = Map.of(
            CREATED, EnumSet.of(PAID, CANCELLED),
            PAID, EnumSet.noneOf(OrderStatus.class),
            CANCELLED, EnumSet.noneOf(OrderStatus.class));

    OrderStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static OrderStatus fromCode(int code) {
        for (OrderStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new BizException("2002", "unknown order status: " + code);
    }

    public void assertCanTransferTo(OrderStatus target) {
        if (!TRANSITIONS.get(this).contains(target)) {
            throw new BizException("2002", "订单状态不允许: " + this + " -> " + target);
        }
    }
}
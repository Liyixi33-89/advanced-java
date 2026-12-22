package dev.growth.trading.interfaces;

import dev.growth.trading.application.PaymentService;
import dev.growth.trading.common.ApiResult;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {
    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    public record CreatePaymentRequest(String orderNo) { }

    public record CallbackRequest(String payNo, String channelTradeNo, BigDecimal amount) { }

    @PostMapping("/mock/pay")
    public ApiResult<Map<String, Object>> pay(@RequestBody CreatePaymentRequest request) {
        return ApiResult.ok(paymentService.createPayment(request.orderNo()));
    }

    @PostMapping("/callback")
    public ApiResult<String> callback(@RequestBody CallbackRequest request) {
        String result = paymentService.handleCallback(request.payNo(), request.channelTradeNo(),
                request.amount(), request.toString());
        return ApiResult.ok(result);
    }
}
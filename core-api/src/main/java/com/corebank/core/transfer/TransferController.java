package com.corebank.core.transfer;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.common.response.ApiResponse;
import com.corebank.core.common.response.SuccessCode;
import com.corebank.core.transfer.dto.TransferRequest;
import com.corebank.core.transfer.dto.TransferResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** F-05 이체, F-09 이체 상태 조회 */
@RestController
@RequestMapping("/transfers")
public class TransferController {

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<TransferResponse>> transfer(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        TransferResult result = transferService.transfer(
                idempotencyKey, request.fromAccountId(), request.toAccountId(), request.amount());

        // FAILED 는 이미 커밋된 상태다. 트랜잭션 밖(여기)에서 예외로 바꿔야 롤백되지 않는다.
        if (Transfer.FAILED.equals(result.response().status())) {
            ErrorCode code = ErrorCode.valueOf(result.response().failReason());
            throw new BusinessException(code);
        }
        SuccessCode code = result.replayed() ? SuccessCode.TRANSFER_REPLAYED : SuccessCode.TRANSFER_COMPLETED;
        return ApiResponse.of(code, result.response());
    }

    @GetMapping("/{idempotencyKey}")
    public ResponseEntity<ApiResponse<TransferResponse>> find(@PathVariable String idempotencyKey) {
        return ApiResponse.of(SuccessCode.OK, transferService.find(idempotencyKey));
    }
}

package com.corebank.core.transfer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 이체 설정(실험 ①②).
 *
 * @param lockMode              동시성 제어 방식. 기본값 NONE(실험 기준 버전)
 * @param optimisticMaxRetries  낙관적 락 충돌 시 재시도 횟수. 0이면 바로 409
 * @param idempotencyMode       멱등키 처리 방식(실험 ②). 기본값 DB_UNIQUE
 */
@ConfigurationProperties("corebank.transfer")
public record TransferProperties(
        @DefaultValue("NONE") LockMode lockMode,
        @DefaultValue("0") int optimisticMaxRetries,
        @DefaultValue("DB_UNIQUE") IdempotencyMode idempotencyMode
) {
}

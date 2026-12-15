package com.corebank.core.mvp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;

/**
 * MVP 체크포인트: 고객 등록 → 계좌 2개 → 입금 → 이체(+재전송) → 출금 → 상태 조회 → 거래내역(커서 페이징)을
 * HTTP 요청으로 한 번에 따라간다. 각 단계의 상태코드·응답 code·잔액을 확인한다. 테스트 후 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MvpScenarioTest {

    @Autowired
    MockMvc mvc;

    @Test
    void 고객부터_거래내역까지_전체_흐름() throws Exception {
        // 1. 고객 등록, 계좌 2개 개설
        long customerId = idOf(postJson("/customers", "{\"name\":\"시나리오\"}")
                .andExpect(status().isCreated()), "$.data.customerId");
        long a = idOf(postJson("/accounts", "{\"customerId\":" + customerId + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("ACCOUNT_OPENED")), "$.data.accountId");
        long b = idOf(postJson("/accounts", "{\"customerId\":" + customerId + "}"), "$.data.accountId");

        // 2. 입금 10,000
        postJson("/accounts/" + a + "/deposits", "{\"amount\":10000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(10000));

        // 3. 이체 3,000 → 같은 키로 재전송하면 200 + 같은 결과, 잔액은 한 번만 빠진다
        String key = UUID.randomUUID().toString();
        String body = "{\"fromAccountId\":" + a + ",\"toAccountId\":" + b + ",\"amount\":3000}";
        transfer(key, body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("TRANSFER_COMPLETED"));
        transfer(key, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("TRANSFER_REPLAYED"));
        mvc.perform(get("/transfers/" + key))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        // 4. 잔액 부족 이체 → 422, 기록은 FAILED 로 남는다
        String failKey = UUID.randomUUID().toString();
        transfer(failKey, "{\"fromAccountId\":" + a + ",\"toAccountId\":" + b + ",\"amount\":999999}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
        mvc.perform(get("/transfers/" + failKey))
                .andExpect(jsonPath("$.data.status").value("FAILED"));

        // 5. 출금 2,000 → A 잔액 5,000, B 잔액 3,000
        postJson("/accounts/" + a + "/withdrawals", "{\"amount\":2000}")
                .andExpect(jsonPath("$.data.balance").value(5000));
        mvc.perform(get("/accounts/" + b)).andExpect(jsonPath("$.data.balance").value(3000));

        // 6. A 거래내역: 최신순 출금 → 이체 → 입금. size=2 면 다음 페이지에 입금 1건
        String page1 = mvc.perform(get("/accounts/" + a + "/transactions").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].txType").value("WITHDRAW"))
                .andExpect(jsonPath("$.data.items[0].balanceAfter").value(5000))
                .andExpect(jsonPath("$.data.items[1].txType").value("TRANSFER"))
                .andExpect(jsonPath("$.data.items[1].entryType").value("DEBIT"))
                .andReturn().getResponse().getContentAsString();
        Number cursor = JsonPath.read(page1, "$.data.nextCursor");

        mvc.perform(get("/accounts/" + a + "/transactions").param("size", "2").param("cursor", cursor.toString()))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].txType").value("DEPOSIT"))
                .andExpect(jsonPath("$.data.nextCursor").doesNotExist());
    }

    @Test
    void 거래내역_요청값_검증() throws Exception {
        mvc.perform(get("/accounts/" + Long.MAX_VALUE + "/transactions"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/accounts/1/transactions").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/accounts/1/transactions").param("from", "2026-12-31").param("to", "2026-12-01"))
                .andExpect(status().isBadRequest());
    }

    private ResultActions postJson(String url, String json) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions transfer(String key, String json) throws Exception {
        return mvc.perform(post("/transfers").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long idOf(ResultActions result, String path) throws Exception {
        Number id = JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
        return id.longValue();
    }
}

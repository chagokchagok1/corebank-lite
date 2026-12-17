package com.corebank.core.batch;

/**
 * 가상 대외기관 결과 파일의 한 줄. 형식(CSV, 첫 줄 헤더):
 *   tx_ref,amount,result_code,processed_at
 *   거래고유번호, 금액(원), 처리결과(0000 = 정상), 처리일시(ISO-8601)
 */
public record ExternalRecord(long lineNo, String txRef, long amount, String resultCode, String processedAt) {

    public static ExternalRecord parse(String line, int lineNo) {
        String[] f = line.split(",", -1);
        if (f.length != 4) {
            throw new IllegalArgumentException("line " + lineNo + ": 필드 수 " + f.length + " (4 필요)");
        }
        return new ExternalRecord(lineNo, f[0].trim(), Long.parseLong(f[1].trim()), f[2].trim(), f[3].trim());
    }
}

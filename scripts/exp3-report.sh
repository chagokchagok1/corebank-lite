#!/usr/bin/env bash
# 실험 ③ 결과 요약(마크다운). 값은 회차 중앙값.
#   scripts/exp3-report.sh experiments/exp3/results/<실행시각>
set -euo pipefail

DIR=${1:?결과 폴더를 지정하세요}

{
  echo "### chunk 크기 비교"
  echo
  jq -s -r '
    def median: sort | .[(length / 2 | floor)];
    def step(s; f): .executions[0].steps[s][f];
    [.[] | select(.scenario == "chunk")] | group_by(.chunk) | sort_by(.[0].chunk)
    | (["chunk", "회차", "전체(s)", "원장 대사(s)", "파일 적재(s)", "대외 대사(s)", "원장 커밋 수", "적재 커밋 수", "검출/주입", "오탐", "중복 행"] | "| " + join(" | ") + " |"),
      ("|" + ([range(11) | "---"] | join("|")) + "|"),
      (.[] | [
        .[0].chunk, length,
        ([.[].executions[0].seconds] | median),
        ([.[] | step("ledgerReconStep"; "seconds")] | median),
        ([.[] | step("externalLoadStep"; "seconds")] | median),
        ([.[] | step("externalReconStep"; "seconds")] | median),
        ([.[] | step("ledgerReconStep"; "commit")] | median),
        ([.[] | step("externalLoadStep"; "commit")] | median),
        "\([.[].eval.detected] | median)/\(.[0].eval.expected)",
        ([.[].eval.false_positive] | median),
        ([.[].eval.duplicate_rows] | median)
      ] | map(tostring) | "| " + join(" | ") + " |")
  ' "$DIR"/*.json
  echo
  echo "### 중단 후 재시작 / 재실행 (원장 대사 중간에 장애 주입)"
  echo
  jq -s -r '
    def median: sort | .[(length / 2 | floor)];
    def order: {"restart": 0, "rerun": 1, "rerun_nocleanup": 2}[.] // 9;
    [.[] | select(.scenario != "chunk")] | group_by(.scenario) | sort_by(.[0].scenario | order)
    | (["방식", "회차", "1차 상태", "2차 상태", "1차(s)", "2차(s)", "2차 원장 읽기 건수", "검출/주입", "오탐", "중복 행", "적재 중복 줄"] | "| " + join(" | ") + " |"),
      ("|" + ([range(11) | "---"] | join("|")) + "|"),
      (.[] | [
        .[0].scenario, length,
        .[0].executions[0].status, .[0].executions[1].status,
        ([.[].executions[0].seconds] | median),
        ([.[].executions[1].seconds] | median),
        ([.[] | .executions[1].steps.ledgerReconStep.read // 0] | median),
        "\([.[].eval.detected] | median)/\(.[0].eval.expected)",
        ([.[].eval.false_positive] | median),
        ([.[].eval.duplicate_rows] | median),
        ([.[].eval.staging_dup_lines] | median)
      ] | map(tostring) | "| " + join(" | ") + " |")
  ' "$DIR"/*.json
  echo
  echo "restart: 같은 식별 파라미터로 재실행(이어서 처리). rerun: 새 실행 + 이전 결과 삭제. rerun_nocleanup: 새 실행, 이전 결과 유지."
} | tee "$DIR/report.md"

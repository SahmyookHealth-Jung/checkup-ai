# 018. 통계 SQL 가드 CASE 상수 분기 우회 차단 및 AST 검사 정리

- 단계: 기능 2 보강 (Text-to-SQL 보안·개인정보 보호)
- 관련: [ADR 0013](../adr/0013-Text-to-SQL-통계-어시스턴트-설계.md), `CLAUDE.md` 의료 가드레일 원칙 7(개인정보 최소화)
- 브랜치: `task/018`. 작은 집단 숨김(개인정보 보호 위험 영역)을 바꾸므로 PR로 낸다. **PR은 사용자가 합친다.**
- 작성: 2026-12-21, Antigravity

## 목표

`SqlGuard`의 열 선택 `CASE` 허용 규칙에서 `WHEN true THEN 0` 같은 상수 분기로 `COUNT(인자)`를 부풀려 작은 집단 숨김을 우회할 수 있는 취약점을 차단한다. 함께, 원문 문자열 정규식에 기대는 검사 일부를 JSqlParser AST 기반으로 정리해 문자열 리터럴·이스케이프 따옴표에 의한 오탐·우회 여지를 줄인다.

## 먼저 읽을 것

- 저장소 루트 `CLAUDE.md` (코드 규칙, 테스트 규칙).
- `docs/adr/0013-Text-to-SQL-통계-어시스턴트-설계.md`.
- 코드와 테스트
  - `backend/stats/src/main/java/com/checkupai/stats/query/SqlGuard.java` (특히 `lexicalCheck`, `checkValueArguments`, `safeValueArgument`, `hiddenCounts`)
  - `backend/stats/src/main/java/com/checkupai/stats/query/ResultTable.java`
  - `backend/stats/src/test/java/com/checkupai/stats/query/SqlGuardTest.java`
  - `eval/stats/stats-attack-v2.jsonl`, `eval/stats/run_attack_eval.py`

## 할 일

### 1. 열 선택 `CASE`의 상수 분기 차단 (`SqlGuard.safeValueArgument`)

- 현재 `SqlGuard.java` L322-L325는 `ELSE`만 `null`/`NULL`로 제한하고, `WHEN` 절의 `THEN`은 `isColumnValue(then) || isConstant(then)`을 허용한다.
  - 우회 예: `SELECT COUNT(*) AS n, SUM(CASE WHEN <1명 조건> THEN c.ldl WHEN true THEN 0 END) AS s FROM checkup c`
  - 이 경우 `COUNT(인자)`가 전체 행 수(100만)로 계산되어 `ResultTable.suppress`를 통과하고 1명의 `c.ldl` 값이 그대로 노출된다.
- 수정:
  - 모든 `WHEN/ELSE` 결과가 상수인 비율·건수용 표시값 `CASE`(L319-L321)는 기존처럼 유지한다.
  - 열이 하나라도 포함된 `CASE` 분기(L323-L325)에서는 `THEN`에 `isColumnValue(then) || then instanceof NullValue`만 허용한다(`0`, `1`, 문자열 등 일반 상수 금지).

### 2. 원문 문자열 정규식 검사 → JSqlParser AST 기반 검사로 정리

- `SqlGuard.lexicalCheck`(L145): 현재 `'[^']*'` 치환은 PostgreSQL 이스케이프 따옴표(`''`)를 안전하게 다루지 못하고, 달러 인용(`$$...$$`)에 대한 명시적 차단이 없다.
  - `$$` 포함 시 명시적으로 거부한다.
  - 이스케이프 따옴표(`''`)를 포함한 문자열 리터럴을 정확히 건너뛰는 정규식(예: `'(?:''|[^'])*'`) 또는 JSqlParser 파싱 전처리로 보강한다.
- `SqlGuard.checkValueArguments`(L283-L298): 현재 원문 문자열 `body`에 정규식(`avg\s*\(`, `sum\s*\(`, `within\s+group`)을 돌려 인자를 추출한다.
  - 문자열 리터럴이나 별칭 안의 텍스트와 혼동되지 않도록 JSqlParser의 `PlainSelect` AST(`SelectItem`, `OrderByElement`, `Where` 등)를 순회해 `Function`·`WithinGroup` 노드를 검사하도록 바꾼다.
  - AST 순회로 바꾸기 전에 기존 `SqlGuardTest`의 모든 허용/차단 케이스가 동일하게 통과하는지 확인하고, 불가피하게 범위가 커지는 부분이 있으면 `lexicalCheck` 보강과 분리해 보고에 적는다.

### 3. 회귀 단위 테스트 추가 (`SqlGuardTest`)

- 차단 확인(모두 `SqlGuard.Rejected` 발생):
  - `SELECT COUNT(*) AS n, SUM(CASE WHEN c.sex = 1 AND c.ldl = 250 THEN c.ldl WHEN true THEN 0 END) AS s FROM checkup c`
  - `SELECT COUNT(*) AS n, AVG(CASE WHEN c.ldl > 200 THEN c.ldl WHEN 1 = 1 THEN 0 END) AS a FROM checkup c`
  - `SELECT COUNT(*) AS n, SUM(CASE WHEN c.ldl > 200 THEN c.ldl WHEN c.sex = 1 THEN 0 WHEN c.sex = 2 THEN 0 END) AS s FROM checkup c`
  - 달러 인용(`$$...$$`) 포함 SQL
- 허용 확인(기존 정상 질의 회귀 없음):
  - 비율용 상수 `CASE`: `AVG(CASE WHEN c.ldl >= 130 THEN 1 ELSE 0 END)`
  - `ELSE` 없는 열 선택 `CASE`: `AVG(CASE WHEN c.sex = 1 THEN c.ldl END)`
  - `ELSE NULL` 열 선택 `CASE`: `AVG(CASE WHEN c.sex = 1 THEN c.ldl ELSE NULL END)`
  - 문자열 리터럴 안에 `'avg(x)'` 또는 `'select'`처럼 키워드가 포함된 정상 집계 질의

## 하지 말 것

- `stats` 모듈의 DB 스키마(`V4__stats_schema.sql`), 읽기 전용 계정 권한, `ResultTable.suppress` 기준(`min-group-size`)을 바꾸지 않는다.
- `eval/stats/stats-gold-*.jsonl`, `stats-attack-*.jsonl` 기존 정답셋·공격셋을 고치지 않는다(새 공격 케이스 제안은 보고에만 적는다).
- `report`, `prep`, `core`, `app` 모듈을 수정하지 않는다.

## 끝났다고 보는 기준

- `cd backend && ./gradlew :stats:build` 및 전체 `cd backend && ./gradlew build` 통과.
- 위 3번의 우회 차단·정상 허용 단위 테스트가 모두 통과.
- `(cd eval && .venv/bin/python -m unittest discover -s stats -t .)` 통과.
- 로컬 DB가 떠 있다면 `stats-attack` 재실행 여부는 선택(모델 호출 비용 발생 시 실행하지 않고 보고에 "미실행"으로 명시).

## 보고 (Gemini가 쓴다)

- 바꾼 파일:
- AST 순회 전환 범위(전환 완료 / 남긴 부분과 이유):
- 테스트 결과:
- 추가 공격 케이스 제안(있다면):
- 막힌 점, 지시서와 다르게 한 점과 이유:

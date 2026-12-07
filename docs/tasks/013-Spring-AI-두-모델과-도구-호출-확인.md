# 013. Spring AI 2.0.1 확인: 두 채팅 모델 동시 사용과 도구 호출

- 단계: SAAS_BRIEF 밖. [ADR 0017](../adr/0017-데이터-경계-정책과-직원용-에이전트.md) A' 구현과 B(온보딩 에이전트)의 사전 확인
- 관련: ADR 0017 결정 5·8, [ADR 0006](../adr/0006-LLM-호출-기록과-식별정보-제거.md)(모든 ChatClient에 거는 Advisor), ADR 0002(모듈 의존 규칙)
- 브랜치: `spike/013`. **합치지 않는다.** 보고만 main에 올린다(아래 "끝났다고 보는 기준")
- 선행: 없음. 010, 012와 따로 해도 된다
- 작성: 2026-12-07, Claude

## 목표

A'와 B의 구현 지시서를 쓰기 전에, Spring AI 2.0.1에서 실제로 되는지 확인해야 할 것이 셋 있다. CLAUDE.md가 경고하듯 인터넷 예제는 대부분 1.x 기준이다. 그래서 jar와 실제 실행으로 확인한다. 이 지시서는 **확인과 보고**가 결과물이고, 제품 코드는 남기지 않는다.

## 먼저 읽을 것

- 저장소 루트 `CLAUDE.md`. 특히 "개발 환경"의 Spring AI 2.x 주의와 모듈 의존 규칙.
- ADR 0017 결정 5(경계 Advisor), 8(에이전트 도구와 권한).
- 코드
  - `backend/core/src/main/java/com/checkupai/core/CoreConfiguration.java`: `ChatClientBuilderCustomizer`로 Advisor 두 개를 거는 곳.
  - `backend/core/src/main/java/com/checkupai/core/llm/LlmCallLoggingAdvisor.java`, `LlmCallContext.java`.
  - `backend/app/src/main/resources/application.yml`과 `application-offline.yml`: `spring.ai.model.chat`로 공급자를 고르는 방식.

## 확인할 것

### 질문 1. Anthropic과 Ollama 채팅 모델을 한 앱에서 동시에 쓸 수 있나

- 지금은 `spring.ai.model.chat`가 하나만 고른다. 둘 다 빈으로 띄우는 방법을 찾는다.
- 확인 후보:
  - 설정 키로 되는 방법. jar 안 `META-INF/spring-configuration-metadata.json`에서 키를 확인한다.
  - `app`에서 한쪽 `ChatModel`을 직접 만드는 방법.
- 둘 다 떴을 때 확인할 것:
  - 구역별 `ChatClient.Builder`를 어떻게 얻나. 기본 빈 하나와 이름 붙인 빈 하나, 또는 다른 방식.
  - `CoreConfiguration`의 `ChatClientBuilderCustomizer`(식별정보 제거, 호출 기록)가 **두 Builder 모두에 걸리나**. 안 걸리면 기록 없이 나가는 호출이 생긴다. CLAUDE.md 위반이다.
  - `llm_call_log.model`에 두 모델 이름이 각각 맞게 남나.
- 임베딩(Ollama bge-m3)과 pgvector 자동 구성이 그대로 동작하나.

### 질문 2. 도구 호출은 2.0.1에서 어떤 모양이고, 우리 Advisor는 무엇을 보나

- `@Tool` 메서드, `ToolCallback`, `ChatClient`에 도구를 넘기는 API를 2.0.1 기준으로 확인한다. 클래스와 메서드 이름을 jar나 공식 문서에서 확인하고 링크나 경로를 적는다.
- 도구를 한 번 쓰는 질문 하나를 Anthropic(Haiku)으로 실행하고 확인한다.
  - 모델 왕복이 여러 번(도구 요청 → 결과 → 최종 답) 일어날 때, `LlmCallLoggingAdvisor`가 **왕복마다** 기록하나, **한 번만** 기록하나. 한 번이면 토큰·비용이 합쳐서 맞게 남나.
  - `PersonalInfoRedactionAdvisor`가 도구 결과 메시지에도 걸리나.
- 도구 실행을 프레임워크가 자동으로 하지 않고 우리 코드가 루프를 돌리는 방식이 되나. 1.x에서는 `internalToolExecutionEnabled` 같은 옵션이었다. 2.0.1의 이름을 확인한다.
  - 이 방식이 필요한 이유: B에서 "허용되지 않은 도구 호출 0"과 "승인 없는 쓰기 0"을 코드가 보장하고 세려면, 도구 호출을 실행 전에 볼 수 있어야 한다.

### 질문 3. Advisor 순서를 하나 더 끼울 수 있나

- 결정 5의 경계 Advisor는 가장 바깥에 둔다. 지금 두 Advisor의 순서(`getOrder`)를 확인한다. 그 바깥에 하나를 더 걸었을 때 요청 문맥(`LlmCallContext` 값)을 읽고, 호출을 막을(예외) 수 있는지 최소 코드로 확인한다.

## 하는 방법

- `spike/013` 브랜치에서 마음대로 고쳐도 된다. `app` 테스트 소스에 `*SpikeIT`(`@Tag("integration")`)를 만들어 확인하는 것을 권한다.
- 실제 모델 호출 상한:
  - Anthropic은 **20회 이하**다(Haiku, 합계 약 $0.05 이하). 입력은 합성 문장이나 "서울의 날씨를 알려 줘" 같은 무해한 문장만 쓴다. 결과지나 정답셋 문장은 쓰지 않는다.
  - Ollama는 설치된 `qwen3:4b`, `bge-m3`만 쓴다.
- 호출 비용은 `llm_call_log`에서 확인해 보고에 적는다.

## 하지 말 것

- `spike/013`을 main에 합치거나 PR로 내지 않는다.
- main의 제품 코드, 설정, Flyway를 바꾸지 않는다.
- 새 실행 의존성을 `libs.versions.toml`에 남기지 않는다. 스파이크 브랜치 안에서는 된다. 필요했다면 보고에 적는다.
- 모델을 새로 받지 않는다(`ollama pull` 금지).

## 끝났다고 보는 기준

- 질문 1~3에 각각 "된다 / 안 된다 / 조건부"와 근거(실행 결과, jar 경로, 공식 문서 링크)가 보고에 있다.
- 된다고 한 것마다 최소 코드 조각(20줄 안쪽)이 보고에 있다. A' 구현 지시서에 그대로 옮길 수 있어야 한다.
- 보고를 채운 이 파일을 `docs/tasks/done/`으로 옮겨 **main에** 커밋한다(`docs: 지시서 013 Spring AI 확인 보고`). 코드는 스파이크 브랜치에만 남는다.

## 보고 (Gemini가 쓴다)

- 질문 1 (두 채팅 모델): 결론, 방법, Customizer가 두 Builder에 걸리는지, 코드 조각
- 질문 2 (도구 호출): 2.0.1 API 이름, 기록이 왕복마다인지, 직접 루프 옵션 이름, 코드 조각
- 질문 3 (Advisor 순서): 결론, 코드 조각
- 실제 호출 횟수와 비용:
- 막힌 점, 예상과 다른 점:

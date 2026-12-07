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

- 확인 기준: Spring AI `2.0.1` (Spring Boot `4.1.2`, Java 21), 스파이크 브랜치 `spike/013` 커밋 `0808e12` (`DualModelSpikeIT`, `ToolCallingSpikeIT`, `BoundaryAdvisorSpikeIT`). 새 실행 의존성 없음.

### 질문 1 (두 채팅 모델): **조건부로 된다**

- **결론**: Anthropic과 Ollama 채팅 모델을 한 앱에서 동시에 띄우고 임베딩(`bge-m3`)·`PgVectorStore`까지 함께 쓸 수 있다. 단, **자동 구성의 기본 `ChatClient.Builder`와 `ChatClientBuilderCustomizer`는 직접 조립한 `Builder`에 자동으로 붙지 않으므로**, `app`에서 두 구역의 `ChatClient.Builder`를 `@Primary` + `@Qualifier("internalChatClientBuilder")`로 정의하고 **둘 다 `ChatClientBuilderConfigurer.configure(...)`를 통과**시켜야 한다.
- **근거 (jar 및 실행 결과)**:
  - `spring-ai-autoconfigure-model-chat-client-2.0.1.jar!/META-INF/spring-configuration-metadata.json`: `spring.ai.model.chat`은 단일 문자열(`java.lang.String`)이라 두 공급자를 동시에 지정하는 키는 없다.
  - `spring-ai-autoconfigure-model-anthropic-2.0.1.jar!/.../AnthropicChatAutoConfiguration.class`, `spring-ai-autoconfigure-model-ollama-2.0.1.jar!/.../OllamaChatAutoConfiguration.class`: 두 자동 구성 모두 `@ConditionalOnProperty(name="spring.ai.model.chat", havingValue="...", matchIfMissing=true)`이다. `spring.ai.model.chat`을 **아예 생략**하면 `anthropicChatModel`과 `ollamaChatModel` 빈이 동시에 생성되지만, `ChatClientAutoConfiguration.chatClientBuilder(...)`(단일 `ChatModel` 주입, `@Scope("prototype")`) 및 기존 `ReportExtractor(ChatClient.Builder, ChatModel, ...)`가 `NoUniqueBeanDefinitionException`으로 실패한다(`DualModelSpikeIT.omittingChatProviderCreatesBothModelsButBreaksDefaultChatClientBuilder` 확인).
  - **권장 방법 (`app`에서 내부 `OllamaChatModel` 조립)**: `spring.ai.model.chat: anthropic`을 유지하면 `AnthropicChatModel`이 유일한 `ChatModel` 빈으로 남아 `ReportExtractor`가 깨지지 않는다. `OllamaApi`는 `OllamaApiAutoConfiguration`(`@ConditionalOnProperty` 없음)이 이미 자동 구성해 두며, `@EnableConfigurationProperties(OllamaChatProperties.class)`로 기존 `application.yml`의 `spring.ai.ollama.chat.*`를 `OllamaChatProperties.toOptions()`로 그대로 재사용할 수 있다. 또한 내부 로컬 모델에만 `RetryPolicy.builder().maxRetries(0)`(재시도 없음)을 독립 적용할 수 있다.
  - **Customizer 적용 여부**: `ChatClient.builder(model)`만 호출하면 `CoreConfiguration`의 `ChatClientBuilderCustomizer`(식별정보 제거·호출 기록)가 **걸리지 않는다**(`llm_call_log` 0건 실측). `ChatClientAutoConfiguration`이 제공하는 `ChatClientBuilderConfigurer.configure(builder)`를 두 Builder 모두에 호출해야 걸린다(`DualModelSpikeIT.manualBuilderSkipsCustomizerUnlessConfigurerIsApplied` 확인). 또한 사용자 `ChatClient.Builder` 빈을 하나라도 선언하면 `ChatClientAutoConfiguration.chatClientBuilder`가 `@ConditionalOnMissingBean`으로 물러나므로 외부(`@Primary`)·내부(`@Qualifier`) 둘 다 `@Scope("prototype")`로 정의해야 한다.
  - **실제 실행 결과** (`DualModelSpikeIT.bothModelsWorkWithGuardrailCustomizerAndEmbeddingPgvectorIntact`):
    - 외부(`claude-haiku-5-5`): `llm_call_log.model = claude-haiku-5-5`, `redactions = {"PHONE": 1}`, `status = SUCCESS`
    - 내부(`qwen3:4b`): `llm_call_log.model = qwen3:4b`, `redactions = {"PHONE": 1}`, `status = SUCCESS`
    - 임베딩(`OllamaEmbeddingModel`, `bge-m3`): 1024차원 벡터 반환 정상. `VectorStore`(`PgVectorStore`): `similaritySearch` 정상(1건 반환). `ReportExtractor`: 정상 주입.
  - 참고: ADR 0017 결정 7의 엔드포인트 키 `spring.ai.anthropic.base-url`(`java.lang.String`)도 `spring-ai-autoconfigure-model-anthropic-2.0.1.jar!/META-INF/spring-configuration-metadata.json`에 존재함을 확인했다.
  - 공식 문서: [Spring AI Reference - ChatClient](https://docs.spring.io/spring-ai/reference/api/chatclient.html) (`ChatClientBuilderConfigurer` 기반 다중 모델 구성)
- **최소 코드 조각 (18줄)**:

```java
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OllamaChatProperties.class)
class DualZoneChatClientConfig {
    @Bean @Primary @Scope("prototype")
    ChatClient.Builder externalChatClientBuilder(ChatModel primary, ChatClientBuilderConfigurer cfg,
            ObjectProvider<ToolCallingAdvisor.Builder<?>> toolAdvisor) {
        return cfg.configure(ChatClient.builder(primary, ObservationRegistry.NOOP, null, null,
                toolAdvisor.getIfAvailable()));
    }
    @Bean("internalChatClientBuilder") @Scope("prototype")
    ChatClient.Builder internalChatClientBuilder(OllamaApi api, OllamaChatProperties props,
            ToolCallingManager toolMgr, ChatClientBuilderConfigurer cfg) {
        RetryTemplate noRetry = new RetryTemplate(RetryPolicy.builder().maxRetries(0).build());
        OllamaChatModel internal = OllamaChatModel.builder().ollamaApi(api)
                .options(props.toOptions()).toolCallingManager(toolMgr).retryTemplate(noRetry).build();
        return cfg.configure(ChatClient.builder(internal));
    }
}
```

### 질문 2 (도구 호출): **된다 (단, 2.0.1에서 자동 실행 구조와 옵션 이름이 1.x와 크게 달라짐)**

- **결론**: `@Tool`/`ToolCallback`/`ChatClient` 도구 호출과 **우리 코드가 직접 제어하는 수동 루프 모두 된다**. 단, 2.0.1에서는 `ChatModel` 내부 도구 루프와 `internalToolExecutionEnabled` 옵션이 제거되고 **`ToolCallingAdvisor`**(`ORDER = Ordered.HIGHEST_PRECEDENCE + 300`)로 이동했다.
- **2.0.1 API 이름과 jar 경로**:
  - `@Tool`, `@ToolParam`: `org.springframework.ai.tool.annotation.{Tool, ToolParam}` (`spring-ai-model-2.0.1.jar`)
  - `ToolCallback`, `FunctionToolCallback`, `MethodToolCallbackProvider`, `ToolCallbacks.from(Object...)`: `org.springframework.ai.tool.*`, `org.springframework.ai.support.ToolCallbacks` (`spring-ai-model-2.0.1.jar`)
  - `ToolCallingChatOptions`, `ToolCallingManager`, `ToolExecutionResult`: `org.springframework.ai.model.tool.*` (`spring-ai-model-2.0.1.jar`)
  - `ChatClient` 전달 메서드: `.tools(Object...)`, `.toolCallbacks(ToolCallback...)`, `.toolCallbacks(List<ToolCallback>)`, `.toolCallbacks(ToolCallbackProvider...)`, `.toolContext(Map<String, Object>)` (`spring-ai-client-chat-2.0.1.jar!/org/springframework/ai/chat/client/ChatClient$ChatClientRequestSpec.class`)
  - 자동 실행 제어: 1.x의 `ToolCallingChatOptions.internalToolExecutionEnabled`는 **2.0.1에 없다**(`AnthropicChatModel`·`OllamaChatModel` 모두 내부 도구 실행 코드가 없음). 대신 `ToolCallingAdvisor` 자동 등록을 끄는 **`AdvisorParams.toolCallingAdvisorAutoRegister(false)`** (`spring-ai-client-chat-2.0.1.jar!/org/springframework/ai/chat/client/AdvisorParams.class`)를 요청/빌더에 붙이거나, 전역 설정 `spring.ai.chat.client.tool-calling.enabled=false`를 쓴다.
  - 공식 문서: [Spring AI Reference - Tool Calling](https://docs.spring.io/spring-ai/reference/api/tools.html)
- **우리 Advisor가 보는 것 (실제 Haiku 실행 결과, `ToolCallingSpikeIT`)**:
  - **기록 단위 (`LlmCallLoggingAdvisor`)**: **왕복마다 기록된다.** `ToolCallingAdvisor.DEFAULT_ORDER`가 `HIGHEST_PRECEDENCE + 300`으로 `LlmCallLoggingAdvisor`(`+2000`)보다 **바깥**에서 재귀 호출(`callAdvisorChain.copy(this).nextCall(...)`)하기 때문이다.
    - 자동 호출 실행(`id=6863, 6864`): 1차(도구 요청) `434 in / 49 out / $0.00006790`, 2차(최종 답) `526 in / 28 out / $0.00006660` -> 총 2행 기록. 두 행의 토큰 합(`960 / 77`)은 `ToolCallingAdvisor`의 `UsageAccumulator`가 최종 `ChatResponse.getMetadata().getUsage()`에 누적한 값(`960 / 77`)과 정확히 일치한다.
  - **식별정보 제거 (`PersonalInfoRedactionAdvisor`)**: 2차 왕복에서도 Advisor 자체는 실행되지만, **도구 결과 메시지(`ToolResponseMessage`)에는 걸리지 않는다(조건부 주의)**. 현재 `PersonalInfoRedactionAdvisor`가 `message instanceof UserMessage`만 검사하기 때문이다. 도구 결과에 합성 전화번호 `010-1234-5678`을 넣어 실험한 결과, 2차 요청의 `ToolResponseMessage`에 전화번호가 그대로 남았다(`ToolCallingSpikeIT.autoToolCallingLogsPerRoundTripAndDoesNotRedactToolResponse`). B에서 도구 결과가 민감 텍스트를 포함할 여지가 있다면 `ToolResponseMessage`도 제거 대상에 포함해야 한다.
  - **직접 루프 실행 (`ToolCallingSpikeIT.manualToolCallingLoopInterceptsToolCallBeforeExecution`)**: `AdvisorParams.toolCallingAdvisorAutoRegister(false)`를 넘기면 1차 호출 뒤 도구가 실행되지 않고(`invocations == 0`), `firstResponse.hasToolCalls() == true`와 `AssistantMessage.ToolCall(name="getWeather", arguments={"city":"서울"})`을 실행 전에 검사할 수 있다. 허용된 것만 `toolCallingManager.executeToolCalls(prompt, firstResponse)`로 실행한 뒤 `conversationHistory()`로 2차 호출해 최종 답을 받았고, `llm_call_log`에 2행(`id=6865, 6866`)이 정확히 남았다.
- **최소 코드 조각 (도구 정의 9줄 + 직접 루프 13줄)**:

```java
class WeatherTools {
    @Tool(description = "지정된 도시의 현재 날씨를 조회한다")
    String getWeather(@ToolParam(description = "도시 이름") String city) {
        return city + " 맑음 22도";
    }
}
// 자동 실행(ToolCallingAdvisor):
ChatResponse res = chatClient.prompt().user("서울 날씨를 조회해 줘")
        .tools(new WeatherTools()).call().chatResponse();
```

```java
ToolCallback[] callbacks = ToolCallbacks.from(tools);
List<Message> history = new ArrayList<>(List.of(new UserMessage("서울 날씨를 조회해 줘")));
ChatResponse res = chatClient.prompt().messages(history).toolCallbacks(callbacks)
        .advisors(AdvisorParams.toolCallingAdvisorAutoRegister(false)).call().chatResponse();
while (res.hasToolCalls()) {
    for (AssistantMessage.ToolCall call : res.getResult().getOutput().getToolCalls()) {
        verifyAllowedAndApproved(call.name(), call.arguments()); // 권한·승인 검사
    }
    Prompt prompt = new Prompt(history, ToolCallingChatOptions.builder().toolCallbacks(callbacks).build());
    history = toolCallingManager.executeToolCalls(prompt, res).conversationHistory();
    res = chatClient.prompt().messages(history).toolCallbacks(callbacks)
            .advisors(AdvisorParams.toolCallingAdvisorAutoRegister(false)).call().chatResponse();
}
```

### 질문 3 (Advisor 순서): **된다**

- **결론**: 현재 Advisor 순서는 `ToolCallingAdvisor.DEFAULT_ORDER`(`HIGHEST_PRECEDENCE + 300`) < `PersonalInfoRedactionAdvisor.ORDER`(`+1000`) < `LlmCallLoggingAdvisor.ORDER`(`+2000`)이다. 경계 Advisor를 **`Ordered.HIGHEST_PRECEDENCE + 100`**에 두면 `ToolCallingAdvisor`까지 포함한 모든 Advisor의 가장 바깥에서 `request.context()`(`LlmCallContext`)를 읽고 예외로 호출을 막을 수 있다.
- **근거 (실행 결과)**: `BoundaryAdvisorSpikeIT.boundaryAdvisorRunsOutermostAndBlocksDisallowedCall` 통과(유료 호출 0회). 차단 시 `DataBoundaryViolationException`이 발생하며 안쪽 Advisor와 `ChatModel`은 한 번도 실행되지 않는다(`modelCalls == 0`). 허용 시 `boundary(+100) -> redaction(+1000) -> logging(+2000) -> model` 순서로 통과한다.
  - 설계 참고: 경계 Advisor가 `LlmCallLoggingAdvisor`(+2000)보다 바깥이므로, **차단된 호출을 `llm_call_log`에도 남기려면** 경계 Advisor가 예외를 던지기 전에 `LlmCallRecorder`에 차단 기록을 남기거나(권장), `LlmCallLoggingAdvisor`를 바깥으로 옮기는 판단이 A' 구현 때 필요하다.
- **최소 코드 조각 (17줄)**:

```java
public class DataBoundaryAdvisor implements CallAdvisor {
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100; // ToolCallingAdvisor(+300) 바깥
    private final String zone;
    private final boolean redactionEnabled;

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        String dataClass = String.valueOf(
                request.context().getOrDefault(LlmCallContext.DATA_CLASS, "IDENTIFIABLE"));
        if ("EXTERNAL".equals(zone) && "IDENTIFIABLE".equals(dataClass) && !redactionEnabled) {
            throw new DataBoundaryViolationException("식별정보 제거 없이 외부 구역 전송 금지");
        }
        return chain.nextCall(request);
    }
    @Override public String getName() { return "DataBoundaryAdvisor"; }
    @Override public int getOrder() { return ORDER; }
}
```

### 실제 호출 횟수와 비용 (`llm_call_log` 조회 기준)

| 모델 | 호출 횟수 | 입력 토큰 | 출력 토큰 | 총 비용 (USD) | 비고 |
|---|---:|---:|---:|---:|---|
| `claude-haiku-5-5` | 5회 (상한 20회) | 1,974 | 158 | $0.00027640 (상한 $0.05) | Q1 1회(`id=6860`), Q2 자동 2회(`id=6863~6864`), Q2 수동 2회(`id=6865~6866`) |
| `qwen3:4b` | 1회 | 40 | 240 | $0.00000000 | Q1 내부 구역(`id=6861`, 지연 36,246ms) |
| `bge-m3` | 1회 (+검색 1회) | - | - | $0 | Q1 임베딩 1024차원 + `PgVectorStore` 검색 |
| `stub-local` | 1회 | 10 | 5 | - | Q1 Customizer 검증(`id=6862`) |

### 막힌 점, 예상과 다른 점

1. **Spring AI 2.0.1에서 `ToolCallingAdvisor`가 기본 자동 등록되며 순서가 `+300`이다**: 1.x의 `internalToolExecutionEnabled`가 사라지고 `ChatClient`의 `ToolCallingAdvisor`가 도구 루프를 담당한다. 기본 순서가 `Ordered.HIGHEST_PRECEDENCE + 300`이어서 기존 `PersonalInfoRedactionAdvisor`(+1000)·`LlmCallLoggingAdvisor`(+2000)보다 바깥에 위치한다. 따라서 경계 Advisor를 진짜 가장 바깥에 두려면 `+300`보다 작은 값(예: `+100`)을 써야 한다.
2. **`PersonalInfoRedactionAdvisor`는 `ToolResponseMessage`를 가리지 않는다**: `UserMessage`만 검사하므로, 도구 호출 결과에 식별정보가 섞여 들어와도 2차 모델 호출에 그대로 전달된다. 또한 `ToolCallingAdvisor`가 `conversationHistory`에 1차 호출 전의 원본 `UserMessage`를 보관하기 때문에, 2차 왕복에서도 `PersonalInfoRedactionAdvisor`가 원본 `UserMessage`를 다시 가리고 `redactions` 개수를 중복 기록한다.
3. **`ChatClient.Builder` 빈 하나만 추가해도 자동 구성 기본 `Builder`가 사라진다**: `ChatClientAutoConfiguration.chatClientBuilder`에 `@ConditionalOnMissingBean`이 붙어 있어, `internalChatClientBuilder`만 추가하면 기본 `ChatClient.Builder`가 없어지므로 외부(`@Primary`)·내부 둘 다 정의해야 한다.
4. **로컬 `qwen3:4b`에서 `spring.ai.ollama.chat.think: false`로 설정돼 있었지만 응답 텍스트에 `</think>` 사고 문장이 포함됐다**: `OllamaChatProperties.toOptions()`는 `thinkOption`을 변환하지만, 로컬 Ollama의 `qwen3:4b` 호출에서 240토큰·36초가 소비됐다(질문 1 확인 자체에는 지장 없음, A' 가설 측정인 지시서 012에서 `think` 옵션 실제 요청 페이로드 확인 권장).

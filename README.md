# tainted-spring-blackbox-tests

마음쉼터(tainted-spring) MSA 테스트베드용 **out-of-process 블랙박스 API 테스트** 하니스입니다.
어떤 서비스 레포의 소스에도 의존하지 않고, **이미 떠 있는 BFF(`http://localhost:8080`)** 를
RestAssured로 외부에서 REST 호출하여 검증합니다. 테스트 케이스는 상위
[`tainted-spring-msa/README.md`](../tainted-spring-msa/README.md) 5·6장의 API 사용 예시를 그대로 반영합니다.

## 특징

- **RestAssured 기반 블랙박스**: 프로세스 외부에서 BFF만 두드림 (in-process Spring 컨텍스트 없음).
- **`BlackBox` JUnit5 태그**: 모든 테스트가 `@BlackBox`(= `@Tag("BlackBox")`)로 표시되며,
  `test` 태스크는 기본적으로 이 태그만 실행합니다.
- **JUnit5 병렬 실행**: 메서드/클래스 모두 `concurrent`. 각 테스트가 **자기 게스트 토큰**으로
  독립 사용자를 만들어 공유 상태가 없으므로 병렬 안전합니다.

## 사전 조건

전체 스택이 떠 있어야 합니다(13개 컨테이너 healthy):

```bash
cd ../tainted-spring-platform
docker compose up -d --wait
```

JDK 21 (Gradle toolchain이 자동 탐색). 빌드 도구는 Gradle wrapper 포함.

## 실행

```bash
# 기본: localhost:8080 대상, BlackBox 태그 전체를 병렬 실행
./gradlew test

# 대상 BFF URL 변경 (둘 중 하나)
./gradlew test -PbaseUri=http://some-host:8080
BLACKBOX_BASE_URI=http://some-host:8080 ./gradlew test

# 특정 클래스만
./gradlew test --tests "com.tainted.blackbox.DiaryApiTest"

# 태그 오버라이드 (필요 시)
./gradlew test -PincludeTags=BlackBox
```

리포트: `build/reports/tests/test/index.html`

## 테스트 매트릭스 (README 5·6장 대응)

| 테스트 클래스 | 대상 | 검증 |
|---|---|---|
| `AuthApiTest` | `/api/v1/auth/**`, 인증 가드 | 게스트 진입, 소셜 로그인(kakao/naver/toss), 토큰 없을 때 401 |
| `DiaryApiTest` | `/api/v1/diaries` | 작성(201), 상세 조회 시 **본문 + mindgraph 그래프 합성**(Kafka 비동기 → Awaitility 폴링) |
| `CommunityApiTest` | `/api/v1/community/**` | 글 목록, 글 작성 → 댓글 → 좋아요 흐름 |
| `CounselingApiTest` | `/api/v1/counseling/**` | 세션 시작, 메시지 전송 시 페르소나 프리픽스(`[수현]`) + **결정론**(같은 입력 → 같은 응답) |
| `MoodTrendsApiTest` | `/api/v1/me/mood-trends` | 200 + `trends` 구조. points는 빈 값이 정상(상위 README 5.5 참고사항) |

## 병렬 안전성 설계

- RestAssured 전역 가변 상태를 두지 않고 **요청마다 `given()` 스펙을 새로 생성**.
- 각 테스트는 `newGuestToken()`으로 **독립 익명 사용자**를 발급 → 테스트 간 데이터 간섭 없음.
- diary.created → mindgraph 비동기 소비는 고정 `sleep` 대신 **Awaitility 폴링**으로 대기.

설정: [`src/test/resources/junit-platform.properties`](src/test/resources/junit-platform.properties)

## 커버리지 측정 (JaCoCo, out-of-process)

각 서비스에 `jacocoagent` 를 주입해 이 블랙박스 스위트가 구동하는 라인 커버리지를 수집할 수 있습니다.
도구·절차는 [`../tainted-spring-platform/jacoco/`](../tainted-spring-platform/jacoco/) 에 있습니다.

```bash
# 에이전트 주입 스택 기동 → (선택)리셋 → 테스트 → 수집
cd ../tainted-spring-platform && docker compose -f docker-compose.yml -f docker-compose.jacoco.yml up -d --wait
cd jacoco && ./collect-coverage.sh   # ./gradlew test 를 내부에서 호출하지 않으므로 테스트는 직접 실행
```

최근 측정(테스트 기여분, 부팅분 제외) — 8개 서비스 라인 커버리지 **단순평균 55.2%**:

| 서비스 | 라인 % | 서비스 | 라인 % |
|---|---|---|---|
| community | 77.4 | analytics | 53.8 |
| diary | 66.8 | bff-gateway | 49.6 |
| mindgraph | 63.1 | counseling | 47.4 |
| auth-user | 44.1 | notification | 39.8 |

> 부팅분까지 포함한 누적 기준으로는 평균 약 77.5%. 자세한 내용은 jacoco 디렉터리의 README 참고.

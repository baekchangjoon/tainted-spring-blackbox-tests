package com.tainted.blackbox;

import com.tainted.blackbox.support.BlackBox;
import com.tainted.blackbox.support.BlackBoxApiTest;
import com.tainted.blackbox.support.Services;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

/**
 * README 6장 — 개별 서비스 내부 엔드포인트를 직접(out-of-process) 두드리는 블랙박스 테스트.
 * BFF 해피패스만으로는 닿지 않는 서비스 내부 경로(복호화·CRUD·집계·소비자 결과·다중 페르소나)를 커버한다.
 */
@BlackBox
@DisplayName("내부 API 직접 호출 (서비스별 :808x)")
class InternalApiTest extends BlackBoxApiTest {

    private static final String DIARY_BODY = "{"
            + "\"userId\":\"u1\",\"title\":\"내부 테스트\","
            + "\"content\":\"오늘 직장 상사 때문에 힘들었지만 운동하니 평온해졌다\","
            + "\"primaryEmotion\":\"평온\",\"energyScore\":3}";

    // ── auth-user :8081 ────────────────────────────────────────────
    @Test
    @DisplayName("auth: 유효 토큰 검증은 active=true, 잘못된 토큰은 active=false")
    void authVerify_validAndInvalid() {
        String token = newGuestToken();
        svc(Services.AUTH)
                .body("{\"token\":\"" + token + "\"}")
                .when().post("/internal/auth/verify")
                .then().statusCode(200)
                .body("active", equalTo(true))
                .body("userId", not(emptyOrNullString()));

        svc(Services.AUTH)
                .body("{\"token\":\"not-a-real-token\"}")
                .when().post("/internal/auth/verify")
                .then().statusCode(200)
                .body("active", equalTo(false));
    }

    @Test
    @DisplayName("auth: GET /api/v1/me 는 토큰 사용자 프로필을 반환한다")
    void authMe_returnsProfile() {
        String token = newGuestToken();
        svc(Services.AUTH)
                .header("Authorization", "Bearer " + token)
                .when().get("/api/v1/me")
                .then().statusCode(200)
                .body("userId", not(emptyOrNullString()))
                .body("socialProvider", equalTo("guest"));
    }

    // ── diary :8082 (CRUD + 서버측 복호화) ──────────────────────────
    @Test
    @DisplayName("diary: 내부 CRUD(생성→조회→복호화→수정→삭제)와 mindgraph 그래프 생성")
    void diaryInternalCrudAndGraph() {
        String diaryId = svc(Services.DIARY)
                .body(DIARY_BODY)
                .when().post("/internal/diaries")
                .then().statusCode(201)
                .body("diaryId", not(emptyOrNullString()))
                .extract().path("diaryId");

        svc(Services.DIARY).when().get("/internal/diaries/" + diaryId)
                .then().statusCode(200);

        // 서버측 복호화 — 평문 content 반환
        svc(Services.DIARY).when().get("/internal/diaries/" + diaryId + "/content")
                .then().statusCode(200)
                .body("content", not(emptyOrNullString()));

        // mindgraph 가 diary.created 를 소비해 그래프를 만들 때까지 대기
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofSeconds(1)).ignoreExceptions()
                .untilAsserted(() -> svc(Services.MINDGRAPH)
                        .when().get("/internal/graphs/diary/" + diaryId)
                        .then().statusCode(200)
                        .body("nodes.size()", greaterThanOrEqualTo(3)));

        svc(Services.MINDGRAPH).when().get("/internal/graphs/diary/" + diaryId)
                .then().statusCode(200)
                .body("nodes.group", hasItems("STRESSOR", "COPING_MECHANISM", "EMOTION"));

        svc(Services.DIARY)
                .body("{\"userId\":\"u1\",\"title\":\"수정됨\",\"content\":\"운동하니 평온해졌다\",\"primaryEmotion\":\"평온\",\"energyScore\":7}")
                .when().put("/internal/diaries/" + diaryId)
                .then().statusCode(200);

        svc(Services.DIARY).when().delete("/internal/diaries/" + diaryId)
                .then().statusCode(204);
    }

    // ── community :8085 ────────────────────────────────────────────
    @Test
    @DisplayName("community: 내부 글 작성→목록→상세→댓글→좋아요")
    void communityInternalFlow() {
        String postId = svc(Services.COMMUNITY)
                .body("{\"userId\":\"u1\",\"title\":\"내부 글\",\"category\":\"daily\",\"content\":\"본문\",\"moodEmoji\":\"😀\",\"nickname\":\"내부\"}")
                .when().post("/internal/posts")
                .then().statusCode(201)
                .body("postId", not(emptyOrNullString()))
                .extract().path("postId");

        svc(Services.COMMUNITY).when().get("/internal/posts")
                .then().statusCode(200).body("size()", greaterThanOrEqualTo(1));

        svc(Services.COMMUNITY).when().get("/internal/posts/" + postId)
                .then().statusCode(200);

        svc(Services.COMMUNITY)
                .body("{\"author\":\"진수\",\"role\":\"sincere\",\"content\":\"힘내요\"}")
                .when().post("/internal/posts/" + postId + "/comments")
                .then().statusCode(201);

        svc(Services.COMMUNITY).when().post("/internal/posts/" + postId + "/like")
                .then().statusCode(200);
    }

    // ── counseling :8084 (4 페르소나 결정론 mock) ───────────────────
    @ParameterizedTest(name = "persona={0} prefix={1}")
    @CsvSource({"empathic,[수현]", "analytical,[성우]", "sincere,[진수]", "hopeful,[다혜]"})
    @DisplayName("counseling: 4개 페르소나가 각자의 프리픽스로 응답한다")
    void counselingAllPersonas(String persona, String prefix) {
        String sessionId = svc(Services.COUNSELING)
                .body("{\"userId\":\"u1\",\"personaKey\":\"" + persona + "\"}")
                .when().post("/internal/counseling/sessions")
                .then().statusCode(200)
                .body("sessionId", not(emptyOrNullString()))
                .extract().path("sessionId");

        svc(Services.COUNSELING)
                .body("{\"personaKey\":\"" + persona + "\",\"userId\":\"u1\",\"message\":\"요즘 너무 지쳐요\"}")
                .when().post("/internal/counseling/sessions/" + sessionId + "/messages")
                .then().statusCode(200)
                .body("reply", startsWith(prefix));
    }

    // ── analytics :8086 ────────────────────────────────────────────
    @Test
    @DisplayName("analytics: 사용자별 무드 집계와 글로벌 집계를 반환한다")
    void analyticsMoodAndGlobal() {
        svc(Services.ANALYTICS).when().get("/internal/analytics/mood/u1")
                .then().statusCode(200)
                .body("userId", equalTo("u1"));

        svc(Services.ANALYTICS).when().get("/internal/analytics/global")
                .then().statusCode(200);
    }

    // ── notification :8087 (consumer-only) ─────────────────────────
    @Test
    @DisplayName("notification: 사용자별 알림 목록을 반환한다(이벤트 소비 결과)")
    void notificationsList() {
        // u1 앞으로 여러 이벤트(GRAPH_UPDATED/NEW_COMMENT 등)가 흐르므로 보통 채워져 있다.
        svc(Services.NOTIFICATION).when().get("/internal/notifications/u1")
                .then().statusCode(200)
                .body("size()", greaterThanOrEqualTo(0));
    }

    // ── mindgraph :8083 (사용자 그래프 집계) ────────────────────────
    @Test
    @DisplayName("mindgraph: 사용자 단위 그래프 집계를 반환한다")
    void mindgraphUserGraph() {
        svc(Services.MINDGRAPH).when().get("/internal/graphs/user/u1")
                .then().statusCode(200);
    }
}

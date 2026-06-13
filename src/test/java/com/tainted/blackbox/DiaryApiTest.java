package com.tainted.blackbox;

import com.tainted.blackbox.support.BlackBox;
import com.tainted.blackbox.support.BlackBoxApiTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;

/** README 5.2 / 6 — 일기 작성과, diary.created → mindgraph 비동기 소비 후의 그래프 합성 조회. */
@BlackBox
@DisplayName("일기 API (/api/v1/diaries)")
class DiaryApiTest extends BlackBoxApiTest {

    // 봉투암호화 본문. STRESSOR(상사) · COPING(운동) · EMOTION(평온) 으로 그래프화됨.
    private static final String DIARY_BODY = "{"
            + "\"userId\":\"u1\","
            + "\"title\":\"오늘의 기록\","
            + "\"content\":\"오늘 직장 상사 때문에 힘들었지만 운동하니 평온해졌다\","
            + "\"primaryEmotion\":\"평온\","
            + "\"energyScore\":3}";

    @Test
    @DisplayName("일기 작성 시 201과 diaryId·요약 필드를 반환한다")
    void createDiary_returns201() {
        String token = newGuestToken();
        authed(token)
                .body(DIARY_BODY)
                .when().post("/api/v1/diaries")
                .then().statusCode(201)
                .body("diaryId", not(emptyOrNullString()))
                .body("primaryEmotion", equalTo("평온"))
                .body("energyScore", equalTo(3));
    }

    @Test
    @DisplayName("일기 상세는 본문 + mindgraph 그래프를 합성해 반환한다 (Kafka 비동기 → 폴링)")
    void getDiary_returnsBodyAndGraph() {
        String token = newGuestToken();
        String diaryId = authed(token)
                .body(DIARY_BODY)
                .when().post("/api/v1/diaries")
                .then().statusCode(201)
                .extract().path("diaryId");

        // diary.created 이벤트가 mindgraph에 소비되어 그래프가 생길 때까지 최대 20초 폴링.
        await().atMost(Duration.ofSeconds(20))
                .pollInterval(Duration.ofSeconds(1))
                .ignoreExceptions()
                .untilAsserted(() ->
                        authed(token)
                                .when().get("/api/v1/diaries/" + diaryId)
                                .then().statusCode(200)
                                .body("graph.nodes.size()", greaterThanOrEqualTo(3)));

        // 합성된 최종 응답 검증: 본문 diaryId 일치 + 그래프 노드 그룹/식별자.
        authed(token)
                .when().get("/api/v1/diaries/" + diaryId)
                .then().statusCode(200)
                .body("diary.diaryId", equalTo(diaryId))
                .body("graph.nodes.group", hasItems("STRESSOR", "COPING_MECHANISM", "EMOTION"))
                .body("graph.nodes.id", hasItems("상사", "운동", "평온"));
    }
}

package com.tainted.blackbox;

import com.tainted.blackbox.support.BlackBox;
import com.tainted.blackbox.support.BlackBoxApiTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.notNullValue;

/**
 * README 5.5 — 무드 추이(analytics 집계).
 * 이 엔드포인트는 인증 토큰의 사용자 기준으로 집계하므로, 새 게스트는 보통 points가 빈 채로
 * 200을 반환한다(README 참고사항). 따라서 빈 값 자체가 정상 — 응답 구조만 검증한다.
 */
@BlackBox
@DisplayName("무드 추이 API (/api/v1/me/mood-trends)")
class MoodTrendsApiTest extends BlackBoxApiTest {

    @Test
    @DisplayName("인증된 호출은 200과 trends 구조(points/count)를 반환한다")
    void moodTrends_authed_returnsStructure() {
        String token = newGuestToken();
        authed(token)
                .when().get("/api/v1/me/mood-trends")
                .then().statusCode(200)
                .body("trends", notNullValue())
                .body("trends.points", notNullValue())
                .body("trends.count", greaterThanOrEqualTo(0));
    }
}

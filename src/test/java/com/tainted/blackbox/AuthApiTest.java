package com.tainted.blackbox;

import com.tainted.blackbox.support.BlackBox;
import com.tainted.blackbox.support.BlackBoxApiTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

/** README 5.1 — 게스트 진입 / 소셜 로그인, 그리고 토큰 없는 호출의 401 가드. */
@BlackBox
@DisplayName("인증 API (/api/v1/auth)")
class AuthApiTest extends BlackBoxApiTest {

    @Test
    @DisplayName("게스트 진입 시 accessToken과 displayName('익명')을 반환한다")
    void guestEntry_returnsToken() {
        api()
                .when().post("/api/v1/auth/guest")
                .then().statusCode(200)
                .body("accessToken", not(emptyOrNullString()))
                .body("displayName", equalTo("익명"));
    }

    @ParameterizedTest(name = "provider={0}")
    @ValueSource(strings = {"kakao", "naver", "toss"})
    @DisplayName("소셜 로그인(mock)은 valid-<provider>-<seed> 토큰으로 accessToken을 발급한다")
    void socialLogin_returnsToken(String provider) {
        api()
                .body("{\"provider\":\"" + provider + "\",\"providerToken\":\"valid-" + provider + "-u1\"}")
                .when().post("/api/v1/auth/login")
                .then().statusCode(200)
                .body("accessToken", not(emptyOrNullString()));
    }

    @Test
    @DisplayName("토큰 없이 보호된 엔드포인트 호출 시 401을 반환한다")
    void protectedEndpoint_withoutToken_returns401() {
        api()
                .when().get("/api/v1/me/mood-trends")
                .then().statusCode(401);
    }
}

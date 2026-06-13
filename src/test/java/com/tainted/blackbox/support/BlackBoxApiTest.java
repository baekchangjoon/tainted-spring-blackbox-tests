package com.tainted.blackbox.support;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.emptyOrNullString;

/**
 * 모든 블랙박스 테스트의 베이스. RestAssured 요청 스펙을 매 호출마다 새로 만들어
 * 전역 가변 상태를 두지 않으므로 병렬 실행에 안전하다.
 */
public abstract class BlackBoxApiTest {

    /** 대상 BFF 베이스 URL (build.gradle 의 systemProperty 로 주입, 기본 http://localhost:8080). */
    protected static final String BASE_URI =
            System.getProperty("blackbox.baseUri", "http://localhost:8080");

    /** 인증 없는 JSON 요청 스펙. */
    protected RequestSpecification api() {
        return given().baseUri(BASE_URI).contentType(ContentType.JSON);
    }

    /** 지정한 서비스 베이스 URL을 직접 두드리는 JSON 요청 스펙(내부 API용). */
    protected RequestSpecification svc(String baseUri) {
        return given().baseUri(baseUri).contentType(ContentType.JSON);
    }

    /** Bearer 토큰을 단 JSON 요청 스펙. */
    protected RequestSpecification authed(String token) {
        return api().header("Authorization", "Bearer " + token);
    }

    /**
     * 새 게스트 토큰을 발급한다. 각 테스트가 자기만의 익명 사용자로 동작하도록 하여
     * 테스트 간 데이터 간섭을 없앤다(병렬 안전성의 핵심).
     */
    protected String newGuestToken() {
        return given().baseUri(BASE_URI)
                .when().post("/api/v1/auth/guest")
                .then().statusCode(200)
                .body("accessToken", not(emptyOrNullString()))
                .extract().path("accessToken");
    }

    static {
        // 응답 본문 파싱 실패 시 디버깅을 쉽게.
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
    }
}

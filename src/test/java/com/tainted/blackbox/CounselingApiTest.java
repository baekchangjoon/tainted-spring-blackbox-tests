package com.tainted.blackbox;

import com.tainted.blackbox.support.BlackBox;
import com.tainted.blackbox.support.BlackBoxApiTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

/** README 5.4 — AI 상담 세션 시작 / 메시지 전송 (결정론적 mock 응답). */
@BlackBox
@DisplayName("AI 상담 API (/api/v1/counseling)")
class CounselingApiTest extends BlackBoxApiTest {

    private static final String EMPATHIC_SESSION = "{\"userId\":\"u1\",\"personaKey\":\"empathic\"}";
    private static final String MESSAGE_BODY =
            "{\"personaKey\":\"empathic\",\"userId\":\"u1\",\"message\":\"요즘 너무 지쳐요\"}";

    @Test
    @DisplayName("세션 시작 시 sessionId를 반환한다")
    void startSession_returnsSessionId() {
        String token = newGuestToken();
        authed(token)
                .body(EMPATHIC_SESSION)
                .when().post("/api/v1/counseling/sessions")
                .then().statusCode(anyOf(is(200), is(201)))
                .body("sessionId", not(emptyOrNullString()));
    }

    @Test
    @DisplayName("메시지 전송 시 페르소나 프리픽스([수현])가 붙은 응답을 반환하고, 같은 입력은 결정론적으로 같은 답을 준다")
    void sendMessage_returnsDeterministicPersonaReply() {
        String token = newGuestToken();

        // 동일한 첫 메시지를 받는 독립 세션 두 개 — 결정론이면 응답이 동일해야 한다.
        String reply1 = firstReply(token);
        String reply2 = firstReply(token);

        assertThat(reply1).startsWith("[수현]");
        assertThat(reply2)
                .as("결정론적 mock: 같은 입력은 항상 같은 응답")
                .isEqualTo(reply1);
    }

    /** 새 empathic 세션을 열고 표준 메시지를 보낸 뒤 reply 를 추출한다. */
    private String firstReply(String token) {
        String sid = authed(token)
                .body(EMPATHIC_SESSION)
                .when().post("/api/v1/counseling/sessions")
                .then().statusCode(anyOf(is(200), is(201)))
                .extract().path("sessionId");

        return authed(token)
                .body(MESSAGE_BODY)
                .when().post("/api/v1/counseling/sessions/" + sid + "/messages")
                .then().statusCode(200)
                .body("reply", startsWith("[수현]"))
                .extract().path("reply");
    }
}

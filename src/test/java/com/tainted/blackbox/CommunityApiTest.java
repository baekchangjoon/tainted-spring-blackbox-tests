package com.tainted.blackbox;

import com.tainted.blackbox.support.BlackBox;
import com.tainted.blackbox.support.BlackBoxApiTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

/** README 5.3 — 익명 커뮤니티 글 목록 / 작성 / 댓글 / 좋아요. */
@BlackBox
@DisplayName("커뮤니티 API (/api/v1/community)")
class CommunityApiTest extends BlackBoxApiTest {

    private static final String POST_BODY = "{"
            + "\"userId\":\"u1\","
            + "\"title\":\"취업이 너무 막막해요\","
            + "\"category\":\"career\","
            + "\"content\":\"이력서 50개를 넣었는데...\","
            + "\"moodEmoji\":\"😭\","
            + "\"nickname\":\"길을잃은갈매기\"}";

    @Test
    @DisplayName("글 목록은 200과 배열을 반환한다")
    void listPosts_returnsArray() {
        String token = newGuestToken();
        authed(token)
                .when().get("/api/v1/community/posts")
                .then().statusCode(200)
                .body("size()", greaterThanOrEqualTo(0));
    }

    @Test
    @DisplayName("글 작성 → 댓글 → 좋아요 흐름이 정상 동작한다")
    void createCommentLikeFlow() {
        String token = newGuestToken();

        // 글 작성 (category ∈ relationship|career|family|mental|daily)
        String postId = authed(token)
                .body(POST_BODY)
                .when().post("/api/v1/community/posts")
                .then().statusCode(201)
                .body("postId", not(emptyOrNullString()))
                .extract().path("postId");

        // 댓글 작성 (role ∈ empathic|analytical|sincere|hopeful)
        authed(token)
                .body("{\"author\":\"수현\",\"role\":\"empathic\",\"content\":\"많이 힘드셨겠어요.\"}")
                .when().post("/api/v1/community/posts/" + postId + "/comments")
                .then().statusCode(anyOf(is(200), is(201)))
                .body("commentId", not(emptyOrNullString()));

        // 좋아요
        authed(token)
                .when().post("/api/v1/community/posts/" + postId + "/like")
                .then().statusCode(200);
    }
}

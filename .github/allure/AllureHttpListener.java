package report;

import io.qameta.allure.Allure;
import io.qameta.allure.restassured.AllureRestAssured;
import io.restassured.RestAssured;
import io.restassured.filter.Filter;
import io.restassured.filter.FilterContext;
import io.restassured.response.Response;
import io.restassured.specification.FilterableRequestSpecification;
import io.restassured.specification.FilterableResponseSpecification;
import java.net.URI;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestPlan;

/** 생성 테스트를 고치지 않고, 모든 HTTP 요청과 응답을 Allure 리포트에 남긴다. */
public class AllureHttpListener implements TestExecutionListener {

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        RestAssured.filters(new CallNameFilter(), new AllureRestAssured());
    }

    /** s404_1 같은 메서드 이름 뒤에 첫 호출의 주소와 응답 코드를 붙인다. */
    static class CallNameFilter implements Filter {
        private final Set<String> named = ConcurrentHashMap.newKeySet();

        @Override
        public Response filter(FilterableRequestSpecification request, FilterableResponseSpecification spec, FilterContext context) {
            Response response = context.next(request, spec);
            Allure.getLifecycle().getCurrentTestCase().filter(named::add).ifPresent(id -> {
                String call = request.getMethod() + " " + URI.create(request.getURI()).getPath() + " → " + response.statusCode();
                Allure.getLifecycle().updateTestCase(id, test -> test.setName(call + " (" + test.getName().replace("()", "") + ")"));
            });
            return response;
        }
    }
}

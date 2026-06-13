package com.tainted.blackbox.support;

/**
 * 개별 서비스의 직접 진입점(README 6장 내부 API). BFF를 거치지 않고 각 서비스 포트를
 * out-of-process 로 두드린다 — 여전히 블랙박스(프로세스 외부 REST)다.
 * 각 URL은 -Dblackbox.&lt;svc&gt;Uri 시스템 프로퍼티로 오버라이드 가능.
 */
public final class Services {
    private Services() {}

    private static String uri(String key, String def) {
        return System.getProperty("blackbox." + key + "Uri", def);
    }

    public static final String AUTH = uri("auth", "http://localhost:8081");
    public static final String DIARY = uri("diary", "http://localhost:8082");
    public static final String MINDGRAPH = uri("mindgraph", "http://localhost:8083");
    public static final String COUNSELING = uri("counseling", "http://localhost:8084");
    public static final String COMMUNITY = uri("community", "http://localhost:8085");
    public static final String ANALYTICS = uri("analytics", "http://localhost:8086");
    public static final String NOTIFICATION = uri("notification", "http://localhost:8087");
}

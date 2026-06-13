package com.tainted.blackbox.support;

import org.junit.jupiter.api.Tag;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 블랙박스 테스트 표시용 합성 어노테이션. JUnit5의 {@code @Tag("BlackBox")} 를 품는다.
 * 빌드의 test 태스크는 기본적으로 이 태그가 붙은 테스트만 실행한다.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("BlackBox")
public @interface BlackBox {
}

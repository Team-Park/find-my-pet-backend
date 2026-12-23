package com.park.animal.common.http.error

import exception.AuthException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.resource.NoResourceFoundException
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import exception.ErrorCode as AuthErrorCode

/**
 * 라이브에서 관측된 오매핑 회귀 방지 (2026-07-04):
 * - 존재하지 않는 경로(NoResourceFoundException) → 500 UNKNOWN_ERROR 로 응답하던 것을 404 로
 * - 필수 파라미터 누락(MissingServletRequestParameterException) → 500 → 400 으로
 */
@ExtendWith(OutputCaptureExtension::class)
class GlobalExceptionMappingTest {
    private val controller = GlobalExceptionController()

    @AfterEach
    fun clearRequest() = RequestContextHolder.resetRequestAttributes()

    @Test
    fun logsExcludeRequestValuesAndCauses(output: CapturedOutput) {
        val original = IllegalStateException("private-fixture")
        controller.unknownException(original)
        controller.authExceptions(AuthException(AuthErrorCode.FORBIDDEN, original))
        assertFalse(output.all.contains("private-fixture"))
    }

    @Test
    fun `알 수 없는 오류 로그에 원인 종류와 발생 위치가 남는다`(output: CapturedOutput) {
        val cause = IllegalArgumentException("private-fixture")

        controller.unknownException(IllegalStateException("private-fixture", cause))

        assertContains(output.all, "type=IllegalStateException<-IllegalArgumentException")
        assertContains(output.all, "at=GlobalExceptionMappingTest.kt:")
        assertFalse(output.all.contains("private-fixture"))
    }

    @Test
    fun `요청 형식 오류 로그에 실제 주소 대신 경로 패턴이 남는다`(output: CapturedOutput) {
        val request = MockHttpServletRequest("GET", "/api/v1/post/private-fixture")
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/post/{postId}")
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))

        controller.missingParameter(MissingServletRequestParameterException("q", "String"))

        assertContains(output.all, "route=GET /api/v1/post/{postId}")
        assertFalse(output.all.contains("private-fixture"))
    }

    @Test
    fun `존재하지 않는 경로는 404 NOT_FOUND_ROUTE`() {
        val e = NoResourceFoundException(HttpMethod.GET, "user/me")

        val res = controller.noResourceFound(e)

        assertEquals(HttpStatus.NOT_FOUND, res.statusCode)
        assertEquals(ErrorCode.NOT_FOUND_ROUTE.name, res.body!!.code)
    }

    @Test
    fun `필수 파라미터 누락은 400 MISSING_PARAMETER`() {
        val e = MissingServletRequestParameterException("q", "String")

        val res = controller.missingParameter(e)

        assertEquals(HttpStatus.BAD_REQUEST, res.statusCode)
        assertEquals(ErrorCode.MISSING_PARAMETER.name, res.body!!.code)
    }
}

package com.park.animal.common.http.error

import com.park.animal.common.http.error.exception.BusinessException
import exception.AuthException
import org.springframework.boot.logging.LogLevel
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.resource.NoResourceFoundException
import org.woo.apm.log.log
import org.woo.http.FailedApiResponseBody
import org.woo.storagesdk.exception.NotAllowedMimeTypeException
import exception.ErrorCode as AuthErrorCode
import exception.LogLevel as AuthLogLevel

@RestControllerAdvice
class GlobalExceptionController {
    @ExceptionHandler(BusinessException::class)
    fun businessException(
        e: BusinessException,
    ): ResponseEntity<FailedApiResponseBody> {
        outputLog(errorCode = e.errorCode, e = e)
        return e.toFailedBody()
    }

    @ExceptionHandler(AuthException::class)
    fun authExceptions(
        e: AuthException,
    ): ResponseEntity<FailedApiResponseBody> {
        outputLog(errorCode = e.errorCode, e = e)
        return e.toFailedBody()
    }

    @ExceptionHandler(NotAllowedMimeTypeException::class)
    fun notAllowedFileType(
        e: NotAllowedMimeTypeException,
    ): ResponseEntity<FailedApiResponseBody> = respond(ErrorCode.NOT_ALLOWED_FILE_TYPE, e)

    @ExceptionHandler(NoResourceFoundException::class)
    fun noResourceFound(
        e: NoResourceFoundException,
    ): ResponseEntity<FailedApiResponseBody> = respond(ErrorCode.NOT_FOUND_ROUTE, e)

    @ExceptionHandler(
        MissingServletRequestParameterException::class,
        MethodArgumentTypeMismatchException::class,
        HttpMessageNotReadableException::class,
    )
    fun missingParameter(
        e: Exception,
    ): ResponseEntity<FailedApiResponseBody> = respond(ErrorCode.MISSING_PARAMETER, e)

    private fun respond(
        code: ErrorCode,
        e: Exception,
    ): ResponseEntity<FailedApiResponseBody> {
        outputLog(errorCode = code, e = e)
        return ResponseEntity.status(code.httpCode).body(code.toFailedResponseBody())
    }

    @ExceptionHandler(Exception::class)
    fun unknownException(
        e: Exception,
    ): ResponseEntity<FailedApiResponseBody> {
        outputLog(errorCode = ErrorCode.UNKNOWN_ERROR, e = e)
        return e.toFailedBody()
    }

    private fun outputLog(errorCode: AuthErrorCode, e: AuthException) {
        when (errorCode.level) {
            AuthLogLevel.ERROR -> log().error(summarize(errorCode.name, e))
            AuthLogLevel.WARN -> log().warn(summarize(errorCode.name, e))
            else -> Unit
        }
    }

    private fun outputLog(errorCode: ErrorCode, e: Exception) {
        when (errorCode.level) {
            LogLevel.ERROR -> log().error(summarize(errorCode.name, e))
            LogLevel.WARN -> log().warn(summarize(errorCode.name, e))
            else -> Unit
        }
    }

    // 예외 메시지와 실제 주소에는 요청 본문, 인증 헤더, SQL 및 업로드 키가 포함될 수 있다.
    // 원인을 추적할 수 있도록 예외 종류, 경로 패턴, 이 서비스 코드의 위치만 남긴다.
    private fun summarize(code: String, e: Exception): String {
        val causes = generateSequence<Throwable>(e) { it.cause }.take(5).toList()
        val frames =
            causes.flatMap { cause ->
                cause.stackTrace.filter { it.className.startsWith("com.park.animal.") && it.lineNumber > 0 }.take(3)
            }.distinct()
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
        val route = request?.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)
        return "errorCode=$code type=${causes.joinToString("<-") { it.javaClass.simpleName }} " +
            "route=${request?.method} $route at=${frames.joinToString(",") { "${it.fileName}:${it.lineNumber}" }}"
    }
}

fun BusinessException.toFailedBody(): ResponseEntity<FailedApiResponseBody> {
    val failedApiResponseBody = this.errorCode.toFailedResponseBody()
    return ResponseEntity.status(this.errorCode.httpCode.value()).body(failedApiResponseBody)
}

fun AuthException.toFailedBody(): ResponseEntity<FailedApiResponseBody> {
    val failedApiResponseBody =
        FailedApiResponseBody(
            code = errorCode.name,
            message = errorCode.message,
        )
    return ResponseEntity.status(this.errorCode.httpCode).body(failedApiResponseBody)
}

fun Exception.toFailedBody(): ResponseEntity<FailedApiResponseBody> {
    val failedApiResponseBody = ErrorCode.UNKNOWN_ERROR.toFailedResponseBody()
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(failedApiResponseBody)
}

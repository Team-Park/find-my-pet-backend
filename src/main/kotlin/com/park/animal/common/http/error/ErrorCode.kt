package com.park.animal.common.http.error

import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LogLevel.ERROR
import org.springframework.boot.logging.LogLevel.WARN
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.woo.grpc.ErrorConverter
import org.woo.http.FailedApiResponseBody

enum class ErrorCode(
    val message: String,
    val httpCode: HttpStatusCode,
    val level: LogLevel,
) {
    NO_BEARER_TOKEN("", HttpStatus.UNAUTHORIZED, WARN),
    EXPIRED_JWT("", HttpStatus.UNAUTHORIZED, WARN),
    PARSE_JWT_FAILED("", HttpStatus.BAD_REQUEST, WARN),
    REISSUE_JWT_TOKEN_FAILURE("", HttpStatus.UNAUTHORIZED, WARN),

    FORBIDDEN("작업을 수행할 권한이 없습니다.", HttpStatus.FORBIDDEN, WARN),

    AUTHENTICATION_RESOLVER_ERROR("", HttpStatus.INTERNAL_SERVER_ERROR, ERROR),
    NOT_FOUND_REQUEST("", HttpStatus.BAD_REQUEST, WARN),

    // user
    NOT_FOUND_USER("user 를 찾을 수 없습니다", HttpStatus.BAD_REQUEST, WARN),

    // post
    INVALID_POST_INPUT("게시글 입력 내용과 첨부 사진을 확인해 주세요.", HttpStatus.BAD_REQUEST, WARN),
    NOT_FOUND_POST("게시글 상세조회 실패", HttpStatus.BAD_REQUEST, WARN),
    FAILURE_UPLOAD_IMAGE("이미지 업로드하는데 실패했습니다.", HttpStatus.INTERNAL_SERVER_ERROR, ERROR),
    NOT_FOUND_POST_IMAGE("게시글 이미지 조회 실패", HttpStatus.BAD_REQUEST, WARN),
    NOT_ALLOWED_FILE_TYPE("허용되지 않는 파일 형식입니다. 이미지(.jpg/.jpeg/.png/.gif)만 업로드할 수 있습니다.", HttpStatus.BAD_REQUEST, WARN),

    // review
    NOT_FOUND_REVIEW("리뷰 상세조회 실패", HttpStatus.BAD_REQUEST, WARN),

    // breed
    NOT_FOUND_BREED("품종을 찾을 수 없습니다", HttpStatus.BAD_REQUEST, WARN),
    MISMATCHED_BREED("선택한 동물 종과 품종이 일치하지 않습니다", HttpStatus.BAD_REQUEST, WARN),

    // flyer
    NOT_FOUND_FLYER("전단지를 찾을 수 없습니다", HttpStatus.BAD_REQUEST, WARN),

    // sighting
    NOT_FOUND_SIGHTING("목격 제보를 찾을 수 없습니다", HttpStatus.BAD_REQUEST, WARN),

    // notification
    NOT_FOUND_NOTIFICATION("알림을 찾을 수 없습니다", HttpStatus.BAD_REQUEST, WARN),

    // bookmark
    NOT_FOUND_BOOKMARK("즐겨찾기 항목을 찾을 수 없습니다", HttpStatus.BAD_REQUEST, WARN),
    DUPLICATE_BOOKMARK("이미 즐겨찾기에 추가된 게시글입니다", HttpStatus.BAD_REQUEST, WARN),

    // http 공통 — 라우트/파라미터 오류를 500 으로 흘리지 않기 위한 명시 매핑
    NOT_FOUND_ROUTE("요청한 경로를 찾을 수 없습니다", HttpStatus.NOT_FOUND, WARN),
    MISSING_PARAMETER("필수 파라미터가 누락되었거나 형식이 잘못되었습니다", HttpStatus.BAD_REQUEST, WARN),

    UNKNOWN_ERROR("알 수 없는 에러", HttpStatus.INTERNAL_SERVER_ERROR, ERROR),
}

fun ErrorCode.toFailedResponseBody(): FailedApiResponseBody =
    FailedApiResponseBody(
        code = this.name,
        message = this.message,
    )

fun ErrorCode.toGrpcError() = ErrorConverter.toGrpcErrorResponse(message = this.message, status = this.httpCode.value())

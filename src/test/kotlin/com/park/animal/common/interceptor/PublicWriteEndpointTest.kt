package com.park.animal.common.interceptor

import annotation.AuthenticationUser
import annotation.PublicEndPoint
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RestController
import kotlin.test.assertEquals

/** 로그인 없이 부를 수 있는 쓰기 API를 고정한다. 새로 공개하려면 이 목록을 함께 바꿔야 한다. */
class PublicWriteEndpointTest {
    private val reads = setOf(RequestMethod.GET, RequestMethod.HEAD, RequestMethod.OPTIONS, RequestMethod.TRACE)

    @Test
    fun onlyShareEventsCanBeWrittenWithoutLogin() {
        val scanner = ClassPathScanningCandidateComponentProvider(false)
        scanner.addIncludeFilter(AnnotationTypeFilter(RestController::class.java))
        val controllers = scanner.findCandidateComponents("com.park.animal").map { Class.forName(it.beanClassName) }

        assertEquals(listOf("POST /api/v1/share-events"), controllers.flatMap(::openWrites).distinct().sorted())
    }

    private fun openWrites(controller: Class<*>): List<String> {
        val base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping::class.java)?.path?.firstOrNull().orEmpty()
        return controller.declaredMethods.flatMap { handler ->
            val mapping = AnnotatedElementUtils.findMergedAnnotation(handler, RequestMapping::class.java)
            val user = handler.parameters.firstNotNullOfOrNull { it.getAnnotation(AuthenticationUser::class.java) }
            val open =
                handler.isAnnotationPresent(PublicEndPoint::class.java) ||
                    controller.isAnnotationPresent(PublicEndPoint::class.java) ||
                    user?.isRequired == false
            if (mapping == null || !open) return@flatMap emptyList()
            // 메서드를 지정하지 않은 매핑은 모든 메서드를 받으므로 쓰기로 본다.
            val methods = mapping.method.ifEmpty { RequestMethod.values() }.filterNot(reads::contains)
            methods.map { "$it $base${mapping.path.firstOrNull().orEmpty()}" }
        }
    }
}

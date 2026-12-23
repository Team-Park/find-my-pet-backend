package com.park.animal.user

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import dto.Passport
import dto.UserContext
import kotlinx.coroutines.runBlocking
import model.Role
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals

class UserControllerTest {
    // 카카오 이메일을 제공하지 않은 회원도 웹이 같은 회원인지 구분할 수 있어야 한다.
    @Test
    fun aMemberWithoutAnEmailIsStillIdentified() = runBlocking {
        val id = UUID.randomUUID()
        val context = UserContext(email = null, userName = null, applicationRole = "ROLE_USER", accessLevel = 0)
        val body = UserController().me(Passport(id, Role.ROLE_USER, "fixture", context))
        assertEquals(id.toString(), ObjectMapper().valueToTree<JsonNode>(body)["data"]["id"]?.asText())
    }
}

package com.park.animal.user

data class UserInfoResponse(
    val id: String,
    val role: String,
    val email: String,
    val name: String?,
)

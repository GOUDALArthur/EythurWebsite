package com.example

import com.example.auth.authModule
import com.example.auth.security.configureSecurity
import com.example.auth.service.UserService
import com.example.inazuma.inazumaModule
import io.ktor.server.application.*

fun main(args: Array<String>) {
    io.ktor.server.netty.EngineMain.main(args)
}

fun Application.module() {
    configureHTTP()
    configureSerialization()
    configureSecurity()
    configureRouting()
    authModule()
    val authUserService = UserService()
    inazumaModule(authUserService::usernames) { userUuid ->
        authUserService.getUserById(userUuid.toString())?.roles?.contains("ADMIN") == true
    }
}

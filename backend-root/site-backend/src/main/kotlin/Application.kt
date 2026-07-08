package com.example

import com.example.auth.authModule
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
    inazumaModule()
}
